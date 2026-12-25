package app.shelf.importer

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.shelf.R
import app.shelf.data.BookSearch
import app.shelf.data.ImportItem
import app.shelf.data.ListMatching
import app.shelf.data.ParsedList
import app.shelf.data.ReadingListEntity
import app.shelf.data.ServiceUnavailable
import app.shelf.data.Titles
import app.shelf.reminder.ReadingReminder
import app.shelf.shelf
import app.shelf.ui.MainActivity
import java.io.File
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

enum class ImportMode { MERGE, REPLACE }

/** What an import left behind, shown on Want to Read until dismissed. */
data class ImportReport(
    val mode: ImportMode,
    val total: Int,
    val added: Int,
    val alreadyOnList: Int,
    /** Lines neither Open Library nor Google Books had a matching book for. */
    val notFound: List<String>,
    /** Books not checked because the services stayed unreachable. */
    val notChecked: List<String>,
    /** Books removed because the list was replaced. */
    val removed: Int,
)

/**
 * Imports a reading list in the background: one book at a time through a paced [BookSearch],
 * so long lists don't trip Open Library's or Google's rate limits. Runs as a WorkManager job with
 * a progress notification, so it keeps going while you read or leave the app. Progress is saved
 * after every book, so a retry or a restart picks up where it stopped without searching again.
 *
 * Merge adds what's missing. Replace does the same, then removes the books that weren't in the
 * import (never ones added by hand after the import started), so a failed import never empties
 * the list.
 */
object ListImport {
    const val WORK_NAME = "list-import"
    const val ACTION_OPEN_LIST = "app.shelf.action.OPEN_READING_LIST"
    const val KEY_DONE = "done"
    const val KEY_TOTAL = "total"
    const val KEY_CURRENT = "current"

    private const val PROGRESS_CHANNEL = "list_import_progress"
    private const val DONE_CHANNEL = "list_import_done"
    internal const val PROGRESS_ID = 20
    internal const val DONE_ID = 21

    private fun dir(context: Context) = File(context.filesDir, "list-import").apply { mkdirs() }
    internal fun jobFile(context: Context) = File(dir(context), "job.json")
    private fun reportFile(context: Context) = File(dir(context), "report.json")

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(PROGRESS_CHANNEL, "Import progress", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Progress while a reading list is imported." }
        )
        manager.createNotificationChannel(
            NotificationChannel(DONE_CHANNEL, "Import finished", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Lets you know when a reading list import is done." }
        )
    }

    /** Saves the list and starts importing it. */
    fun start(context: Context, list: ParsedList, mode: ImportMode) {
        val job = JSONObject().apply {
            put("mode", mode.name)
            put("startedAt", System.currentTimeMillis())
            put("items", JSONArray().apply { list.items.forEach { put(it.toJson()) } })
            put("outcomes", JSONArray())
        }
        jobFile(context).writeText(job.toString())
        reportFile(context).delete()
        NotificationManagerCompat.from(context).cancel(DONE_ID)
        val request = OneTimeWorkRequestBuilder<ListImportWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        jobFile(context).delete()
        NotificationManagerCompat.from(context).cancel(PROGRESS_ID)
    }

    fun report(context: Context): ImportReport? = runCatching {
        val o = JSONObject(reportFile(context).takeIf { it.exists() }?.readText() ?: return null)
        fun strings(name: String) = o.optJSONArray(name)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        ImportReport(
            mode = ImportMode.valueOf(o.getString("mode")),
            total = o.getInt("total"),
            added = o.getInt("added"),
            alreadyOnList = o.getInt("already"),
            notFound = strings("notFound"),
            notChecked = strings("notChecked"),
            removed = o.optInt("removed"),
        )
    }.getOrNull()

    fun dismissReport(context: Context) {
        reportFile(context).delete()
        NotificationManagerCompat.from(context).cancel(DONE_ID)
    }

    internal fun saveReport(context: Context, r: ImportReport) {
        reportFile(context).writeText(JSONObject().apply {
            put("mode", r.mode.name)
            put("total", r.total)
            put("added", r.added)
            put("already", r.alreadyOnList)
            put("notFound", JSONArray(r.notFound))
            put("notChecked", JSONArray(r.notChecked))
            put("removed", r.removed)
        }.toString())
    }

    private fun openListIntent(context: Context) = PendingIntent.getActivity(
        context, 2,
        Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_LIST)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    internal fun progressNotification(context: Context, done: Int, total: Int, current: String?, cancel: PendingIntent) =
        NotificationCompat.Builder(context, PROGRESS_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_book)
            .setContentTitle("Importing reading list")
            .setContentText(current?.let { "$done of $total · $it" } ?: "$done of $total")
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openListIntent(context))
            .addAction(0, "Cancel", cancel)
            .build()

    @SuppressLint("MissingPermission") // checked by canNotify
    internal fun notifyDone(context: Context, r: ImportReport) {
        if (!ReadingReminder.canNotify(context)) return
        val missing = r.notFound.size + r.notChecked.size
        val title = if (r.notChecked.isEmpty()) "Reading list imported" else "Reading list import stopped"
        val text = buildString {
            append(if (r.added == 1) "1 book added" else "${r.added} books added")
            if (r.alreadyOnList > 0) append(", ${r.alreadyOnList} already on your list")
            if (r.notFound.isNotEmpty()) append(". ${r.notFound.size} not found")
            if (r.notChecked.isNotEmpty()) append(". ${r.notChecked.size} not checked: no connection")
            append(".")
            if (missing > 0) append(" Tap to see which.")
        }
        val n = NotificationCompat.Builder(context, DONE_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_book)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openListIntent(context))
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(DONE_ID, n)
    }
}

class ListImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext
    private val dao = app.shelf.db.readingList()
    private val search = BookSearch(app, paced = true)

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(0, 0, null)

    private fun foreground(done: Int, total: Int, current: String?): ForegroundInfo {
        val cancel = WorkManager.getInstance(app).createCancelPendingIntent(id)
        val n = ListImport.progressNotification(app, done, total, current, cancel)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(ListImport.PROGRESS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(ListImport.PROGRESS_ID, n)
    }

    override suspend fun doWork(): Result {
        val file = ListImport.jobFile(app)
        val job = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return Result.success()
        val mode = ImportMode.valueOf(job.getString("mode"))
        val startedAt = job.getLong("startedAt")
        val items = job.getJSONArray("items").let { a -> (0 until a.length()).map { ImportItem.fromJson(a.getJSONObject(it)) } }
        val outcomes = job.getJSONArray("outcomes")

        runCatching { setForeground(foreground(outcomes.length(), items.size, null)) }
            .onFailure { Log.w(TAG, "Couldn't run in the foreground; continuing in the background", it) }

        for (i in outcomes.length() until items.size) {
            val item = items[i]
            setProgress(workDataOf(ListImport.KEY_DONE to i, ListImport.KEY_TOTAL to items.size, ListImport.KEY_CURRENT to item.label()))
            runCatching { setForeground(foreground(i, items.size, item.label())) }
            val outcome = try {
                importOne(item, addedAt = item.addedAt ?: (startedAt - i))
            } catch (e: ServiceUnavailable) {
                Log.w(TAG, "Services unreachable at ${item.label()}", e)
                if (runAttemptCount < MAX_ATTEMPTS) return Result.retry() // resumes at this book
                return finish(job, items, mode, startedAt, stoppedAt = i)
            }
            outcomes.put(outcome)
            file.writeText(job.toString())
        }
        return finish(job, items, mode, startedAt, stoppedAt = null)
    }

    /** {"state": "added" | "already" | "notFound", "id": row id when it's on the list}. */
    private suspend fun importOne(item: ImportItem, addedAt: Long): JSONObject {
        fun outcome(state: String, id: Long? = null) = JSONObject().put("state", state).apply { id?.let { put("id", it) } }
        val existing = dao.all()
        existing.firstOrNull { e ->
            (item.key != null && e.key == item.key) ||
                (item.isbn != null && e.isbn == item.isbn) ||
                (item.title.isNotBlank() && Titles.sameTitle(e.title, item.title) && Titles.sameAuthor(item.author, e.authors))
        }?.let { return outcome("already", it.id) }

        if (item.key != null) {
            // From a Shelf backup: already identified, so only the cover is fetched.
            val cover = search.coverFor(item.key)?.let { search.downloadCover(it, item.key) }
                ?: search.match(item.title, item.author, item.isbn)?.coverUrl?.let { search.downloadCover(it, item.key) }
            val id = dao.insert(
                ReadingListEntity(
                    key = item.key, title = item.title, authors = item.author, year = item.year,
                    pages = item.pages, isbn = item.isbn, description = item.description,
                    coverPath = cover, addedAt = addedAt, finishedAt = item.finishedAt,
                )
            )
            return outcome("added", id)
        }

        val result = search.match(item.title, item.author, item.isbn) ?: return outcome("notFound")
        existing.firstOrNull { it.key == result.key }?.let { return outcome("already", it.id) }
        val id = dao.insert(search.entityFor(result, addedAt))
        return if (id > 0) outcome("added", id) else outcome("already")
    }

    private suspend fun finish(job: JSONObject, items: List<ImportItem>, mode: ImportMode, startedAt: Long, stoppedAt: Int?): Result {
        val outcomes = job.getJSONArray("outcomes").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        var removed = 0
        if (mode == ImportMode.REPLACE && stoppedAt == null) {
            val kept = outcomes.mapNotNull { o -> o.optLong("id", 0).takeIf { it > 0 } }.toSet()
            // Finished books stay: they're a record of what you've read, and shared text leaves them out.
            ListMatching.match(dao.all(), app.shelf.db.books().all())
                .filter { it.finishedAt == null }.map { it.entity }
                .filter { it.id !in kept && it.addedAt < startedAt }.forEach { e ->
                dao.delete(e.id)
                e.coverPath?.let { File(it).delete() }
                removed++
            }
        }
        val report = ImportReport(
            mode = mode,
            total = items.size,
            added = outcomes.count { it.getString("state") == "added" },
            alreadyOnList = outcomes.count { it.getString("state") == "already" },
            notFound = outcomes.indices.filter { outcomes[it].getString("state") == "notFound" }.map { items[it].label() },
            notChecked = stoppedAt?.let { items.drop(it).map(ImportItem::label) }.orEmpty(),
            removed = removed,
        )
        ListImport.saveReport(app, report)
        ListImport.jobFile(app).delete()
        ListImport.notifyDone(app, report)
        return Result.success()
    }

    private companion object {
        const val TAG = "ShelfImport"
        const val MAX_ATTEMPTS = 5
    }
}

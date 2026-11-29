package app.shelf.ui

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import app.shelf.data.Recommendation
import app.shelf.importer.ListImport
import app.shelf.reader.ReaderActivity
import app.shelf.reminder.ReadingReminder
import app.shelf.shelf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: LibraryViewModel by viewModels()
    private val readingList: ReadingListViewModel by viewModels()

    /** Want to Read is open. Lives here so notifications and shared lists can open it. */
    private var showList by mutableStateOf(false)
    private var lastBackPress = 0L

    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        holdSplash(installSplashScreen())
        super.onCreate(savedInstanceState)
        showList = savedInstanceState?.getBoolean(STATE_SHOW_LIST) ?: false
        enableEdgeToEdge()
        setContent {
            ShelfTheme {
                // Kept out here so the library keeps its scroll position while Want to Read is open.
                val libraryGrid = rememberLazyGridState()
                AnimatedContent(
                    targetState = showList,
                    transitionSpec = { pushTransition(forward = targetState) },
                    label = "screen",
                ) { listOpen ->
                    if (listOpen) {
                        ReadingListScreen(
                            viewModel = readingList,
                            onBack = { showList = false },
                            onOpenBook = { viewModel.open(it, ::startReader) },
                        )
                    } else {
                        // Back from the library asks for a second press, so a stray swipe doesn't close Shelf.
                        BackHandler { confirmExit() }
                        LibraryScreen(
                            viewModel = viewModel,
                            readingList = readingList,
                            gridState = libraryGrid,
                            onOpenReadingList = { showList = true },
                            onOpenReader = ::startReader,
                        )
                    }
                }
                // A recommendation link that was opened, over whichever screen is showing.
                IncomingRecommendationSheet(readingList, onShowList = { showList = true })
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
        askForNotificationsOnce()
    }

    /**
     * Keeps the launch screen up until the library is ready and at least [SPLASH_MIN_MS] have
     * passed (never more than [SPLASH_MAX_MS]), then fades it out while the icon grows a little,
     * so it doesn't vanish the instant the first frame is drawn.
     */
    private fun holdSplash(splash: SplashScreen) {
        val start = SystemClock.uptimeMillis()
        splash.setKeepOnScreenCondition {
            val elapsed = SystemClock.uptimeMillis() - start
            elapsed < SPLASH_MAX_MS && (elapsed < SPLASH_MIN_MS || !viewModel.ready.value)
        }
        splash.setOnExitAnimationListener { provider ->
            val view = provider.view
            val icon = runCatching { provider.iconView }.getOrNull()
            icon?.animate()?.scaleX(1.12f)?.scaleY(1.12f)?.setDuration(SPLASH_FADE_MS)
                ?.setInterpolator(DecelerateInterpolator())?.start()
            view.animate()
                .alpha(0f)
                .setDuration(SPLASH_FADE_MS)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .withEndAction { provider.remove() }
                .start()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHOW_LIST, showList)
    }

    private fun confirmExit() {
        val now = System.currentTimeMillis()
        if (now - lastBackPress < EXIT_WINDOW_MS) {
            finish()
        } else {
            lastBackPress = now
            Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun startReader() = startActivity(Intent(this, ReaderActivity::class.java))

    private fun handleIntent(intent: Intent) {
        // Debug builds only: `adb shell am start -n app.shelf/.ui.MainActivity --ez debug_reminder true`
        // posts the morning reminder right away.
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable && intent.getBooleanExtra("debug_reminder", false)) {
            intent.removeExtra("debug_reminder")
            shelf.appScope.launch { ReadingReminder.show(applicationContext, force = true) }
            moveTaskToBack(true)
            return
        }

        when (intent.action) {
            // A book recommended by a friend, from a link like https://emilioobertoh.github.io/shelf/r/#t=Dune…
            Intent.ACTION_VIEW -> {
                val rec = intent.data?.let(Recommendation::parse)
                intent.action = null
                if (rec != null) readingList.openRecommendation(rec)
                else Toast.makeText(this, "That link isn't a book recommendation.", Toast.LENGTH_SHORT).show()
                return
            }
            ListImport.ACTION_OPEN_LIST -> {
                intent.action = null
                showList = true
                return
            }
            // A list shared from another app, such as a Google Keep note sent to Shelf.
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                intent.action = null
                // A recommendation message shared to Shelf instead of its link tapped.
                val rec = text?.let(Recommendation::find)
                when {
                    rec != null -> readingList.openRecommendation(rec)
                    !text.isNullOrBlank() -> {
                        showList = true
                        readingList.readImportText(text)
                    }
                }
                return
            }
        }
        if (intent.action != ReadingReminder.ACTION_OPEN_BOOK) return
        val bookId = intent.getLongExtra(ReadingReminder.EXTRA_BOOK_ID, -1)
        intent.action = null // don't reopen the book after a rotation or back navigation
        if (bookId > 0) viewModel.openById(bookId, ::startReader)
    }

    private companion object {
        const val STATE_SHOW_LIST = "show_list"
        const val EXIT_WINDOW_MS = 2_000L
        const val SPLASH_MIN_MS = 900L
        const val SPLASH_MAX_MS = 2_500L
        const val SPLASH_FADE_MS = 450L
    }

    /** Asks for notification permission the first time, so the morning reminder can be shown. */
    private fun askForNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33 || ReadingReminder.canNotify(this)) return
        lifecycleScope.launch {
            val settings = shelf.settings
            if (settings.askedNotifications.first() || !settings.reminder.first().enabled) return@launch
            settings.setAskedNotifications()
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

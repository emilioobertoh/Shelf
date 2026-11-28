package app.shelf.ui

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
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
import androidx.lifecycle.lifecycleScope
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
            }
        }
        if (savedInstanceState == null) handleIntent(intent)
        askForNotificationsOnce()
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
            ListImport.ACTION_OPEN_LIST -> {
                intent.action = null
                showList = true
                return
            }
            // A list shared from another app, such as a Google Keep note sent to Shelf.
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                intent.action = null
                if (!text.isNullOrBlank()) {
                    showList = true
                    readingList.readImportText(text)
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

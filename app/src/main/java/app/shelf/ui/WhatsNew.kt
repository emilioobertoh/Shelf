package app.shelf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One version of Shelf and what it brought. */
class Release(val versionCode: Int, val name: String, val date: String, val changes: List<String>)

/**
 * Every release, newest first. Add an entry here (and raise versionCode) for each APK you share:
 * the newest entries since someone's last version are what the What's New sheet marks as new.
 */
val Releases = listOf(
    Release(
        4, "0.1.3", "December 2026",
        listOf(
            "Brightness control in the reader: tap the sun next to Contents. Shelf remembers your setting next time you read.",
            "Highlights: long chapter names are shortened so the date always shows.",
            "A welcome for new readers, and this What's New after each update. You can open it again from the ⋮ menu.",
        ),
    ),
    Release(
        3, "0.1.2", "November 29, 2026",
        listOf(
            "Recommend a book to a friend: tap Recommend in a book's details to send it with its cover. If they use Shelf, one tap adds it to their Want to Read.",
            "Long-press a book in your library to see its details, mark it as finished or recommend it.",
            "Import a reading list from text, a Google Keep note or a backup, and export yours.",
            "Press Back twice to leave Shelf, so a stray swipe doesn't close it.",
            "A smoother launch screen.",
        ),
    ),
    Release(
        2, "0.1.1", "November 26, 2026",
        listOf(
            "Fixed bulleted lists that sometimes drew over each other.",
            "Hyphenation is now off by default, so selecting text starts in the right place. Turn it on in Aa › Customize.",
            "Highlights are listed newest first.",
        ),
    ),
    Release(
        1, "0.1.0", "November 18, 2026",
        listOf(
            "The first version of Shelf: your EPUB library, a reader with themes and fonts, highlights and notes, quotes shared as Instagram Stories, reading goals with a morning reminder, and Want to Read.",
        ),
    ),
)

/** What to show over the library when Shelf opens. */
sealed interface Intro {
    /** First open after installing. */
    data object Welcome : Intro

    /** After an update, or from the menu. Releases newer than [since] are marked New; null marks none. */
    data class WhatsNew(val since: Int?) : Intro
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntroSheet(intro: Intro, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        ) {
            when (intro) {
                Intro.Welcome -> Welcome()
                is Intro.WhatsNew -> WhatsNewList(intro.since)
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
            ) {
                Text(if (intro == Intro.Welcome) "Get Started" else "Continue", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun Welcome() {
    Text("Welcome to Shelf", fontSize = 28.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    Text(
        "A quiet place to read your EPUB books. Everything stays on your phone: no account, no ads.",
        fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(22.dp))
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Feature("Your library", "Choose the folder with your EPUB books. Shelf finds them and opens each one where you left off. Long-press a book for its details.")
        Feature("Read your way", "Tap the middle of the page for the controls: themes, fonts, text size and brightness.")
        Feature("Highlights and notes", "Select text to highlight it, add a note, or share a quote as an Instagram Story.")
        Feature("Reading goals", "Set minutes a day and books a year. A morning reminder helps keep your streak.")
        Feature("Want to Read", "Find books on Open Library to read next, and recommend the ones you love to friends.")
    }
}

@Composable
private fun Feature(title: String, text: String) {
    Row {
        Box(
            Modifier
                .padding(top = 7.dp)
                .size(8.dp)
                .background(Accent, CircleShape),
        )
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(text, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WhatsNewList(since: Int?) {
    Text("What's New", fontSize = 28.sp, fontWeight = FontWeight.Bold)
    Releases.forEach { release ->
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Shelf ${release.name}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (since != null && release.versionCode > since) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "New",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier
                        .background(Accent, RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        Text(release.date, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            release.changes.forEach { change ->
                Row {
                    Text("•", fontSize = 15.sp, color = Accent, modifier = Modifier.width(16.dp))
                    Text(change, fontSize = 15.sp, lineHeight = 21.sp)
                }
            }
        }
    }
}

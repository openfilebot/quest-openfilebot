package app.openfilebot.vr.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openfilebot.vr.look.IconButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Slab
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.model.CardPage

/** The near card: one thing at a time, in front of everything it is about. */
@Composable
fun CardPane() {
    val app = LocalApp.current
    // While the card fades out there is no page any more; it goes on showing the one it had.
    var last by remember { mutableStateOf<CardPage?>(null) }
    val page = app.state.card ?: last
    SideEffect { last = page }
    when (page) {
        null -> Unit
        CardPage.SignIn -> SignInPage()
        is CardPage.PhoneCode -> PhoneCodePage(page.why)
        CardPage.WalletMade -> WalletMadePage()
        is CardPage.AddTokens -> AddTokensPage(page.groupKey)
        CardPage.RecoveryWords -> RecoveryWordsPage()
        is CardPage.Item -> ItemPage(page.id)
        is CardPage.AddToList -> AddToListPage(page.entries)
        is CardPage.ListOfFilms -> ListPage(page.id)
        CardPage.Me -> MePage()
        is CardPage.Settings -> SettingsPage(page.tab)
        CardPage.Guide -> GuidePage()
        is CardPage.LastCrash -> LastCrashPage(page.text)
    }
}

/** The head of every card. The way out is a cross, or an arrow when there is another card behind it. */
@Composable
internal fun CardFrame(
    title: String,
    lead: String? = null,
    closable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val app = LocalApp.current
    Slab(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 22.dp, bottom = 26.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (closable && app.state.cardDepth > 1) {
                    IconButton(Icons.Left, "Back", { app.commands.closeCard() })
                    Spacer(Modifier.width(8.dp))
                }
                Column(Modifier.weight(1f)) {
                    Txt(title, style = Type.Title, maxLines = 2)
                }
                if (closable && app.state.cardDepth <= 1) {
                    IconButton(Icons.Close, "Close", { app.commands.closeCard() })
                }
            }
            if (lead != null) {
                Spacer(Modifier.height(4.dp))
                Txt(lead, color = Look.Ash)
            }
            Spacer(Modifier.height(18.dp))
            content()
        }
    }
}

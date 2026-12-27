package app.openfilebot.vr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.Membership
import app.openfilebot.vr.look.HoldButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Note
import app.openfilebot.vr.look.Tone
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.CardPage

/** Who you are here, and the wallets this headset knows. */
@Composable
internal fun MePage() {
    val app = LocalApp.current
    val account = app.account
    val active by account.active.collectAsState()
    val known by account.identities.collectAsState()
    val live by account.live.collectAsState()
    val backedUp by account.backedUp.collectAsState()
    val library by app.parts.library().state.collectAsState()
    var leaving by remember { mutableStateOf(false) }
    val me = active ?: return
    val here = account.isHere(me)

    CardFrame(account.nameOf(me)) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Txt(me.address, style = Type.Exact, color = Look.Ash)
                val groups = library.daos.filter { it.membership == Membership.MEMBER && !it.isPublicGroup }
                Txt(
                    when (groups.size) {
                        0 -> "It is in no group yet, so only what is open to everyone plays."
                        1 -> "It opens ${groups.first().name}."
                        else -> "It opens ${groups.size} groups: ${groups.take(3).joinToString { it.name }}${if (groups.size > 3) " and more" else ""}."
                    },
                )
                when {
                    here && !backedUp -> Note("The twelve words are not written down yet. If this headset is lost, so is the wallet.", tone = Tone.TROUBLE)
                    here -> Note("The twelve words are written down.", tone = Tone.DONE)
                    live -> Note("Your phone is connected. It is asked before anything new is unlocked.", tone = Tone.DONE, icon = Icons.Phone)
                    else -> Note("Your phone is not connected right now. You are asked to connect it when something needs unlocking.", icon = Icons.Phone)
                }
                account.trouble?.let { Note(it, tone = Tone.TROUBLE) }
                Spacer(Modifier.height(2.dp))
                WordButton("Add unlock tokens", { app.commands.openTokens(null) }, icon = Icons.Token)
                if (here) WordButton("The twelve words", { app.state.openCard(CardPage.RecoveryWords) }, icon = Icons.Key)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                val others = known.filter { it.id != me.id }
                if (others.isNotEmpty()) {
                    Txt("Also on this headset", Modifier.padding(start = 14.dp, bottom = 6.dp), style = Type.Small, color = Look.Ash)
                    for (other in others) {
                        Line(
                            account.nameOf(other), { account.switchTo(other) { app.commands.goHome(firstTime = true) } },
                            detail = "Watch as this one", icon = if (account.isHere(other)) Icons.Headset else Icons.Phone,
                        )
                    }
                }
                Line("Add a phone’s wallet", { app.commands.signInWithPhone() }, icon = Icons.Phone)
                if (known.none { account.isHere(it) }) {
                    Line("Make a wallet here", { app.commands.makeWallet() }, icon = Icons.Headset)
                }
                Line("Remove this wallet", { leaving = !leaving }, detail = "And everything it kept on this headset", icon = Icons.Trash)
                if (leaving) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Txt(
                            if (here) {
                                if (backedUp) {
                                    "Its tokens stay at its address. Only the twelve words can reach them after this."
                                } else {
                                    "Its twelve words are not written down. After this, nothing can reach what it holds. Ever."
                                }
                            } else {
                                "What it kept, its lists and what it watched go. The wallet itself is on your phone and stays there."
                            },
                            color = Look.Paper,
                        )
                        HoldButton(
                            if (account.removing) "Removing" else "Hold to remove it", { account.remove(me) { left -> if (left) app.commands.goHome(firstTime = true) } },
                            icon = Icons.Trash, grave = true, enabled = !account.removing,
                        )
                    }
                }
            }
        }
    }
}

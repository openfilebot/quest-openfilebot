package app.openfilebot.vr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.DataDao
import app.ipfsmedia.core.library.Membership
import app.ipfsmedia.core.library.countOf
import app.openfilebot.vr.handoff.QrMatrix
import app.openfilebot.vr.look.Glyph
import app.openfilebot.vr.look.HoldButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Note
import app.openfilebot.vr.look.Pressable
import app.openfilebot.vr.look.QrCard
import app.openfilebot.vr.look.Quiet
import app.openfilebot.vr.look.Ring
import app.openfilebot.vr.look.Tone
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.Weight
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.CardPage
import app.openfilebot.vr.model.Channel
import app.openfilebot.vr.model.Deposit
import app.openfilebot.vr.model.PhoneLink
import app.openfilebot.vr.model.Words
import java.math.BigInteger

/** Two doors, the same size. Neither is the "advanced" one. */
@Composable
internal fun SignInPage() {
    val app = LocalApp.current
    val account = app.account
    CardFrame("Who’s watching?", closable = false) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Door(
                icon = Icons.Phone,
                title = "Use my phone’s wallet",
                text = "Scan a code with it. What you already hold decides what opens here.",
                extra = if (account.phonesWork) null else "Not in this version",
                onPress = { app.commands.signInWithPhone() },
            )
            Door(
                icon = Icons.Headset,
                title = "Make a wallet here",
                text = "Kept on this headset. Send it unlock tokens, and what they open, opens.",
                extra = if (account.making) "Making it" else null,
                onPress = { app.commands.makeWallet() },
            )
        }
        Spacer(Modifier.height(18.dp))
        account.trouble?.let { Note(it, tone = Tone.TROUBLE) }
            ?: Txt("Your wallet is who you are here. There is no account and no password.", color = Look.Ash)
    }
}

@Composable
private fun RowScope.Door(icon: ImageVector, title: String, text: String, extra: String?, onPress: () -> Unit) {
    Pressable(onPress = onPress, modifier = Modifier.weight(1f).fillMaxHeight(), shape = Look.Block, name = title) { hand ->
        val ink = if (hand.on) Look.Ink else Look.Paper
        Column(
            Modifier.fillMaxSize().background(if (hand.on) Look.Amber else Look.Raised, Look.Block)
                .border(1.dp, Look.Edge, Look.Block).padding(28.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Glyph(icon, size = 56.dp, color = ink)
            Spacer(Modifier.height(20.dp))
            Txt(title, style = Type.Heading, color = ink)
            Spacer(Modifier.height(8.dp))
            Txt(text, color = if (hand.on) Look.Ink else Look.Ash)
            if (extra != null) {
                Spacer(Modifier.height(12.dp))
                Txt(extra, style = Type.Label, color = ink)
            }
        }
    }
}

/**
 * The code, and the three honest ways to get it off a pair of lenses. A phone's camera cannot see
 * into a headset the way an eye can, and pretending otherwise would leave people waving phones about.
 */
@Composable
internal fun PhoneCodePage(why: String?) {
    val app = LocalApp.current
    val account = app.account
    val page by account.page.collectAsState()
    val walletHere = remember { account.walletAppHere() }
    CardFrame(if (why == null) "Scan this with your phone" else "Your phone’s wallet", lead = why) {
        val phone = account.phone
        if (phone is PhoneLink.Failed) {
            Quiet(Icons.Phone, phone.what, Modifier.fillMaxSize(), phone.todo, "New code".takeIf { account.phonesWork }) { app.commands.askPhone() }
            return@CardFrame
        }
        val code = (phone as? PhoneLink.Ready)?.code
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                QrCard(code, "Sign-in code", Modifier.size(300.dp))
                Spacer(Modifier.height(12.dp))
                Txt("Good for five minutes", style = Type.Small, color = Look.Ash)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Way(Icons.Lens, "Hold your phone to a lens", "The code fills the view and stays put while you take the headset off.") {
                    WordButton("Fill the lenses", { app.state.lens = true }, enabled = code != null)
                }
                Way(
                    Icons.Link, "Or open this on your phone or computer",
                    if (page == null) "Needs the headset and the phone on the same Wi-Fi." else null,
                ) {
                    page?.let { Txt(it, style = Type.BigDigits) }
                }
                Way(Icons.Cast, "Or scan it from a cast", "If you are casting to a phone or a screen, the code is on it now.")
                if (walletHere) WordButton("Use a wallet on this headset", { account.openWalletHere() }, enabled = code != null)
            }
        }
    }
    // Leaving by any door stops waiting: a link nobody is looking at must not stay alive.
    DisposableEffect(Unit) { onDispose { if (app.state.card !is CardPage.PhoneCode) account.stopAsking() } }
}

@Composable
private fun Way(icon: ImageVector, title: String, text: String?, content: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Glyph(icon, Modifier.padding(top = 1.dp), size = 26.dp)
        Spacer(Modifier.width(16.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Txt(title, style = Type.Strong)
            if (text != null) Txt(text, style = Type.Small, color = Look.Ash)
            content()
        }
    }
}

/**
 * The code and nothing else, fixed to the lenses. Black all round, because the camera sets its
 * exposure by whatever is brightest.
 */
@Composable
fun LensPane() {
    val app = LocalApp.current
    val phone = app.account.phone
    val deposit = app.account.deposit
    val code: QrMatrix? = (phone as? PhoneLink.Ready)?.code
        ?: deposit?.let { waiting -> remember(waiting.link) { QrMatrix.of(waiting.link) } }
    // A code that ran out, or tokens that have landed: there is nothing left to scan.
    val over = phone is PhoneLink.Failed || deposit?.arrived == true
    LaunchedEffect(over) { if (over) app.state.lens = false }
    Column(
        Modifier.fillMaxSize().background(Color.Black, Look.Surface).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        QrCard(code, "Code, filling the lenses", Modifier.size(430.dp), corner = 12.dp)
        Spacer(Modifier.height(20.dp))
        Txt("Take the headset off, with a thumb over the small sensor between the lenses so they stay lit. Then hold your phone’s camera up to one lens.", style = Type.Heading, align = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Txt(if (app.state.hands) "Pinch to go back" else "Press any button to go back", color = Look.Ash, align = TextAlign.Center)
    }
}

/** The headset has a wallet now. What it can do, what it cannot, and what happens if it is lost. */
@Composable
internal fun WalletMadePage() {
    val app = LocalApp.current
    val address by app.account.address.collectAsState()
    CardFrame("This headset has a wallet", closable = false) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Txt(address.orEmpty(), style = Type.Exact, color = Look.Ash)
            Note("It is empty. Films open once it holds the token their group asks for.", icon = Icons.Token)
            Note("It can only unlock films. It cannot send anything, so nothing can be taken from it here.", icon = Icons.Lock)
            Note("Twelve words are its only copy. Without them, what you send here is lost if the headset is.", icon = Icons.Key)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WordButton("Add unlock tokens", {
                // The groups to choose from come with the first look at what there is.
                app.commands.goHome(firstTime = true)
                app.commands.openTokens(null)
            }, weight = Weight.MAIN, icon = Icons.Token)
            WordButton("Look around first", { app.commands.goHome(firstTime = true) })
            WordButton("Write down the words", { app.state.openCard(CardPage.RecoveryWords) }, icon = Icons.Key)
        }
    }
}

/** Sending a token to this wallet, watched until it is here. */
@Composable
internal fun AddTokensPage(groupKey: String?) {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    if (groupKey == null) {
        ChooseGroup(library.daos)
        return
    }
    val group = library.dao(groupKey)
    val deposit = app.account.deposit
    LaunchedEffect(groupKey) { app.account.watchFor(groupKey) }
    CardFrame(group?.name ?: "This group", lead = group?.about) {
        when {
            group == null -> Quiet(Icons.Group, "This group is not listed right now", Modifier.fillMaxSize(), "Refresh, then look again.")
            group.chain == null -> Quiet(Icons.Group, "This group uses a network this app does not know", Modifier.fillMaxSize())
            deposit == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Ring(size = 40.dp) }
            deposit.arrived -> Arrived(group)
            else -> Waiting(group, deposit)
        }
    }
}

@Composable
private fun ChooseGroup(groups: List<DataDao>) {
    val app = LocalApp.current
    val refresh by app.parts.refresh().state.collectAsState()
    CardFrame("Which group?", lead = "Each one asks for its own token.") {
        val known = groups.filter { !it.isPublicGroup && it.chain != null && it.itemCount > 0 }
        if (known.isEmpty() && refresh.running) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Ring(size = 40.dp) }
        } else if (known.isEmpty()) {
            Quiet(Icons.Group, "No groups yet", Modifier.fillMaxSize(), "They appear once the wall has been refreshed.", "Refresh") { app.commands.refreshNow() }
        } else {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(known, key = { it.key }) { group ->
                    Line(
                        text = group.name,
                        detail = listOfNotNull(countOf(group.itemCount, "upload"), group.chain?.label).joinToString(" · "),
                        icon = if (group.membership == Membership.MEMBER) Icons.Check else Icons.Token,
                        onPress = { app.commands.chooseGroup(group.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Waiting(group: DataDao, deposit: Deposit) {
    val app = LocalApp.current
    val page by app.account.page.collectAsState()
    val reading = deposit.reading
    val code = remember(deposit.link) { QrMatrix.of(deposit.link) }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.width(260.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            QrCard(code, "Code to send tokens to this wallet", Modifier.size(260.dp))
            Spacer(Modifier.height(10.dp))
            WordButton("Fill the lenses", { app.state.lens = true })
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt(Words.rule(group, reading?.decimals, reading?.symbol), style = Type.Heading)
            Progress(deposit)
            page?.let {
                Column {
                    Txt("Or open this on your phone", style = Type.Small, color = Look.Ash)
                    Txt(it, style = Type.BigDigits)
                }
            }
            Column {
                Txt("Send to, on ${group.chain?.label.orEmpty()} only", style = Type.Small, color = Look.Ash)
                Txt(deposit.owner, style = Type.Exact)
            }
            if (group.chain?.isTestnet == true) {
                Note("${group.chain?.label} is a test network. Send test tokens only.", tone = Tone.TROUBLE)
            }
        }
    }
}

/** `Have 0 of 10 NIGHT`, and that somebody is still looking. */
@Composable
private fun Progress(deposit: Deposit) {
    val reading = deposit.reading
    Row(verticalAlignment = Alignment.CenterVertically) {
        Ring(size = 20.dp)
        Spacer(Modifier.width(12.dp))
        val held = reading?.held
        val text = when {
            held == null && deposit.trouble -> "Cannot reach ${deposit.group.chain?.label}. Still trying."
            held == null -> "Looking at this wallet"
            reading?.decimals == null && held == BigInteger.ZERO -> "Nothing here yet. Watching ${deposit.group.chain?.label}."
            else -> {
                val places = reading?.decimals ?: 0
                val have = Words.amount(held, places)
                val need = Words.amount(deposit.needed, places)
                "Have $have of $need ${reading?.symbol.orEmpty()}".trim() + ". Watching ${deposit.group.chain?.label}."
            }
        }
        Txt(text, color = Look.Ash)
    }
}

@Composable
private fun Arrived(group: DataDao) {
    val app = LocalApp.current
    Quiet(
        Icons.Kept, "You’re in", Modifier.fillMaxSize(),
        "${group.name} opens for you now: ${countOf(group.itemCount, "upload")}.", "Watch something",
    ) {
        app.state.channel = Channel.Group(group.key)
        app.commands.goHome()
    }
}

/**
 * The twelve words. Behind the headset's own lock, behind a hold, and gone the moment the card closes
 * or the headset comes off.
 */
@Composable
internal fun RecoveryWordsPage() {
    val app = LocalApp.current
    val account = app.account
    val words = account.words
    DisposableEffect(Unit) { onDispose { account.hideWords() } }
    CardFrame("The twelve words", lead = "Whoever has these has the wallet. They are its only copy.") {
        if (words == null) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Note("Have paper and a pen beside you. A photo or a note on a phone can be copied without you knowing.", icon = Icons.Pencil)
                Note("If you are casting, stop now. Everyone watching the cast would see them.", icon = Icons.Cast)
                account.trouble?.let { Note(it, tone = Tone.TROUBLE) }
            }
            HoldButton("Hold to show them", { account.showWords() }, icon = Icons.Eye)
        } else {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (row in words.withIndex().toList().chunked(3)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for ((index, word) in row) {
                            Row(
                                Modifier.weight(1f).background(Look.Raised, Look.Picture).padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt("${index + 1}", Modifier.width(30.dp), style = Type.Digits, color = Look.Ash)
                                Txt(word, style = Type.Exact)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WordButton("I wrote them down", {
                    account.wordsWrittenDown()
                    app.commands.closeCard()
                }, weight = Weight.MAIN)
                WordButton("Hide them", { account.hideWords() })
            }
        }
    }
}

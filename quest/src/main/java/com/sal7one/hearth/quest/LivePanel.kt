package com.sal7one.hearth.quest

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Dwell only on the measured Start/Stop control. No eye tracking or camera access is needed. */
@Composable private fun LiveButton(desk: QuestDesk, stop: Boolean, enabled: Boolean = true, action: () -> Unit) {
    val title = if (stop) "Stop live" else "Start live"
    val icon = if (stop) Icons.Rounded.Stop else Icons.Rounded.Mic
    val tint = if (stop) Apricot else Mint
    if (!desk.headAim || !enabled) {
        Action(title, icon, selected = true, enabled = enabled, tint = tint, onClick = action)
        return
    }
    var area by remember { mutableStateOf<Rect?>(null) }
    var cursor by remember { mutableStateOf<Offset?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    val activate by rememberUpdatedState(action)
    val live = desk.live
    val epoch = desk.sessionEpoch
    LaunchedEffect(area, epoch, stop, live.provider, live.useMeta, live.useService, live.follow) {
        val target = area ?: return@LaunchedEffect
        val hold = HeadHold()
        while (desk.headAim && desk.page == Page.Listen && desk.overlay == null &&
            epoch == desk.sessionEpoch && stop == live.active) {
            // Measure only presented frames. A stall cannot complete the hold in the background.
            val now = withFrameMillis { it }
            if (!desk.headAim || epoch != desk.sessionEpoch || stop != live.active) break
            val aim = desk.room.headAim()
            cursor = aim
            progress = hold.sample(now, aim?.let { it in target })
            if (progress == 1f) activate()
            delay(24)
        }
    }
    Box(Modifier.onGloballyPositioned {
        val root = it.findRootCoordinates().size
        val bounds = it.boundsInRoot()
        if (root.width > 0 && root.height > 0) {
            area = Rect(bounds.left / root.width, bounds.top / root.height,
                bounds.right / root.width, bounds.bottom / root.height)
        }
    }.drawWithContent {
        drawContent()
        val hit = area ?: return@drawWithContent
        val point = cursor ?: return@drawWithContent
        if (hit.isEmpty) return@drawWithContent
        val center = Offset((point.x - hit.left) / hit.width * size.width,
            (point.y - hit.top) / hit.height * size.height)
        val radius = 15.dp.toPx()
        drawCircle(Ink, 7.dp.toPx(), center)
        drawCircle(White, 4.dp.toPx(), center)
        if (progress > 0f) {
            drawCircle(Ink, radius, center, style = Stroke(6.dp.toPx()))
            drawArc(White, -90f, progress * 360f, false, center - Offset(radius, radius),
                Size(radius * 2, radius * 2), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
    }) {
        Action(title, icon, selected = true, tint = tint, onClick = action)
    }
}

/** The connected build also starts local. Opt in to sending final text separately for every run. */
@Composable internal fun LiveStart(desk: QuestDesk) {
    val context = LocalContext.current.applicationContext
    val live = desk.live
    val (speech, local) = liveAssets()
    val service = if (live.useService) desk.translator else null
    val provider = live.provider
    val cloud = provider?.let { desk.speech[it] }
    val installed = desk.speechLibrary?.installed.orEmpty()
    val hasLocalSpeech = if (live.headset == HeadsetSpeech.Vosk) speech else live.headset in installed
    val missing = when {
        live.useService && service == null -> "Connect a translator in Plugins or choose SMaLL-100."
        !live.useService && !local -> if (services == null) "Install the Live APK with SMaLL-100 for offline translation."
            else "Choose a text service or install the Live APK with SMaLL-100."
        provider != null && cloud == null -> "Select $provider to connect your speech key."
        provider == null && !live.useMeta && !hasLocalSpeech -> "Open Presets → On headset → Choose speech to install a model."
        provider == null && !live.useMeta && live.headset.profile != null && desk.speechLibrary?.working != null ->
            "Wait for the model transfer to finish or cancel it in Presets."
        else -> null
    }
    val route = when {
        provider != null -> "Audio to ${provider.name}   ·   ${cloud?.model.orEmpty()}"
        service != null -> "Text sent to ${service.providerLabel}"
        else -> "On this headset"
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceEvenly) {
        Bar {
            Box(Modifier.size(64.dp).background(Mint, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.GraphicEq, null, tint = Ink, modifier = Modifier.size(38.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Live subtitles", color = White, fontWeight = FontWeight.SemiBold, fontSize = 32.sp)
                Text("English   →   ${desk.target}    ·    $route", color = if (provider == null && service == null) Mint else Apricot,
                    fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Action("Presets", Icons.Rounded.Tune) { desk.show(Overlay.LiveSetup) }
            Action("Head aim", Icons.Rounded.CenterFocusStrong, selected = desk.headAim) { desk.toggleHeadAim() }
            LiveButton(desk, stop = false, enabled = missing == null) {
                desk.status = ""
                if (desk.room.authorizeLive(live.follow)) {
                    desk.voice.stop()
                    desk.replay.stop()
                    val input = when {
                        provider != null -> checkNotNull(cloud).input(context)
                        live.useMeta -> LiveMic(context)
                        else -> HearthMic(context, live.headset)
                    }
                    live.start(input, desk.language, service) { LiveModel.open(context) }
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(Soft.copy(alpha = .65f), RoundedCornerShape(24.dp))
            .padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Bar {
                Text("Speech", color = BlueGrey, fontSize = 20.sp, modifier = Modifier.width(132.dp))
                Action(if (live.headset == HeadsetSpeech.Vosk) "Hearth · Vosk" else live.headset.title,
                    selected = provider == null && !live.useMeta, enabled = hasLocalSpeech) {
                    live.provider = null
                    live.useMeta = false
                }
                Action("Meta", selected = live.useMeta && provider == null) { live.provider = null; live.useMeta = true }
                if (services != null) for (option in SpeechProvider.entries) {
                    Action(option.name, if (provider == option) Icons.Rounded.Cloud else null,
                        selected = option == provider, tint = Apricot) {
                        desk.configureSpeech = option
                        desk.show(Overlay.Speech)
                    }
                }
            }
            Bar {
                Text("Translation", color = BlueGrey, fontSize = 20.sp, modifier = Modifier.width(132.dp))
                Action("SMaLL-100", selected = !live.useService, enabled = local) { live.useService = false }
                if (services != null) {
                    Action(desk.translator?.providerLabel ?: "Text service", selected = service != null, tint = Apricot) {
                        if (desk.translator == null) desk.show(Overlay.Services) else live.useService = true
                    }
                } else {
                    Tag(if (local) "Offline model" else "No bundled model", if (local) Mint else Apricot)
                }
                Space()
                Action("Face follow", Icons.Rounded.Face, selected = live.follow) { desk.setLiveFollow(!live.follow) }
            }
        }
        val help = when {
            missing != null -> missing
            provider != null -> "Ask everyone first. " +
                (if (provider == SpeechProvider.ElevenLabs) "All microphone audio streams to ElevenLabs. "
                else "Nearby audio goes to ${provider.name}. ") +
                (if (service != null) "Final text goes to ${service.providerLabel}. " else "Translation stays local. ") + "Charges may apply."
            service != null -> "With everyone’s consent, send each final English line to your service. Audio and camera stay local."
            live.follow -> "Ask first. The mic hears everyone nearby. The camera follows one visible face. Look down to stop."
            else -> "Ask first. The mic hears everyone nearby. Captions stay on the panel with the camera off."
        }
        Column {
            Words(help, false, 19, 2, BlueGrey)
            if (desk.headAim) Words("Hold the dot on Start or Stop for 2 seconds. Look away to cancel.", false, 18, 2, Mint)
        }
    }
}

/** During Live, leave the wearer's line of sight clear. The desk moves below the face overlay. */
@Composable internal fun LiveMonitor(desk: QuestDesk) {
    val live = desk.live
    val reading = live.reading
    val line = reading.line
    val tracking = when {
        !live.follow -> "Panel only"
        !live.microphone -> "Starting"
        desk.faceState == FaceState.FOLLOWING -> "Following one face"
        desk.faceState == FaceState.UNAVAILABLE -> "Camera unavailable · Panel only"
        desk.faceState == FaceState.AMBIGUOUS -> "Multiple faces · Panel only"
        else -> "Looking for one face"
    }
    Column(Modifier.fillMaxSize().glass(38, Mint, desk.contrast).padding(26.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Bar {
            Box(Modifier.size(12.dp).background(if (live.microphone) Mint else Apricot, CircleShape))
            Tag(if (live.microphone) "LIVE  ·  ${live.sourceLabel}" else "LOADING", if (live.provider != null) Apricot else Mint)
            Tag("English → ${desk.target}", White)
            Space()
            Tag(tracking)
            LiveButton(desk, stop = true) {
                desk.suspendSession()
                desk.status = "Live stopped. Mic and camera off."
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
            if (line == null) {
                Icon(Icons.Rounded.GraphicEq, null, Modifier.size(74.dp).align(Alignment.CenterHorizontally), tint = Mint)
                Words(live.status, false, 30, 2)
                if (live.microphone) Words("Keep talking. Pause between sentences.", false, 22, color = BlueGrey)
            } else {
                if (desk.lines != Lines.Target) Words(line.original, false, desk.font, 4)
                if (desk.lines != Lines.English) {
                    val target = line.translation
                    if (target != null) Words(target, desk.language == "ar", desk.font + 4, 4, Mint)
                    else if (desk.lines == Lines.Target) Words(if (reading.pending) "Translating…" else "Listening…", false, 23)
                }
                if (reading.partial != null && reading.partial != line.original && desk.lines != Lines.Target) {
                    Spacer(Modifier.height(14.dp))
                    Words(reading.partial, false, 22, 2, BlueGrey)
                }
            }
        }
        Bar {
            val route = if (live.provider != null) "Audio to ${live.sourceLabel}" else "Local audio"
            Tag(route + (if (live.useService) " · Text to ${desk.translator?.providerLabel.orEmpty()}" else " · SMaLL-100"), Mint)
            Space()
            Text(reading.notice ?: if (reading.pending) "Translating…" else if (line == null) "" else live.status,
                color = if (reading.notice != null) Apricot else BlueGrey, fontSize = 18.sp,
                modifier = Modifier.widthIn(max = 620.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The connected build also starts local. Opt in to sending final text separately for every run. */
@Composable internal fun LiveStart(desk: QuestDesk) {
    val context = LocalContext.current.applicationContext
    val live = desk.live
    val local = remember(context) { LiveModel.bundled(context) }
    val speech = remember(context) {
        runCatching { "final.mdl" in context.assets.list("$SPEECH_ASSET/am").orEmpty() }.getOrDefault(false)
    }
    val service = if (live.useService) desk.translator else null
    val provider = live.provider
    val cloud = provider?.let { desk.speech[it] }
    val ready = (local || service != null) && if (provider == null) (speech || live.useMeta) else cloud != null
    val route = when {
        provider != null -> "Audio to ${provider.name}   ·   ${cloud?.model.orEmpty()}"
        service != null -> "Text sent to LibreTranslate"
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
            Action("Start live", Icons.Rounded.Mic, selected = true, enabled = ready) {
                desk.status = ""
                if (desk.room.authorizeLive(live.follow)) {
                    desk.voice.stop()
                    desk.replay.stop()
                    val input = when {
                        provider != null -> checkNotNull(cloud).input(context)
                        live.useMeta -> LiveMic(context)
                        else -> HearthMic(context)
                    }
                    live.start(input, desk.language, service) { LiveModel.open(context) }
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(Soft.copy(alpha = .65f), RoundedCornerShape(24.dp))
            .padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Bar {
                Text("Speech", color = BlueGrey, fontSize = 20.sp, modifier = Modifier.width(132.dp))
                Action("Hearth · Vosk", selected = provider == null && !live.useMeta, enabled = speech) {
                    live.provider = null
                    live.useMeta = false
                }
                Action("Meta", selected = live.useMeta && provider == null) { live.provider = null; live.useMeta = true }
                if (services != null) for (option in SpeechProvider.entries) {
                    Action(option.name, Icons.Rounded.Cloud, selected = option == provider, tint = Apricot) {
                        desk.configureSpeech = option
                        desk.show(Overlay.Speech)
                    }
                }
            }
            Bar {
                Text("Translation", color = BlueGrey, fontSize = 20.sp, modifier = Modifier.width(132.dp))
                Action("SMaLL-100", selected = service == null, enabled = local) { live.useService = false }
                if (services != null) {
                    Action("LibreTranslate", selected = service != null, tint = Apricot) {
                        if (desk.translator == null) desk.show(Overlay.Services) else live.useService = true
                    }
                } else {
                    Tag(if (local) "Offline model" else "No bundled model", if (local) Mint else Apricot)
                }
                Space()
                Action("Face follow", Icons.Rounded.Face, selected = live.follow) { live.follow = !live.follow }
            }
        }
        val help = when {
            !ready -> "Use the Live APK with models or configure available engines."
            provider != null -> "Ask everyone first. Nearby audio goes to ${provider.name}. " +
                (if (service != null) "Final text goes to LibreTranslate. " else "Translation stays local. ") + "Charges may apply."
            service != null -> "With everyone’s consent, send each final English line to your service. Audio and camera stay local."
            live.follow -> "Ask first. The mic hears everyone nearby. The camera follows one visible face. Look down to stop."
            else -> "Ask first. The mic hears everyone nearby. Captions stay on the panel with the camera off."
        }
        Words(help, false, 19, 2, BlueGrey)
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
            Action("Stop live", Icons.Rounded.Stop, selected = true, tint = Apricot) {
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
            Tag(route + (if (live.useService) " · Text to LibreTranslate" else " · SMaLL-100"), Mint)
            Space()
            Text(reading.notice ?: if (reading.pending) "Translating…" else if (line == null) "" else live.status,
                color = if (reading.notice != null) Apricot else BlueGrey, fontSize = 18.sp,
                modifier = Modifier.widthIn(max = 620.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

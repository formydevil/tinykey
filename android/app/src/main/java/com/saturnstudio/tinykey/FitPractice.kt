package com.saturnstudio.tinykey

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Type a few lines; the board learns where the thumbs land and reshapes its keys. The intended key is known here, so a
 * tap that lands on the neighbor still teaches the right one. Each session starts afresh, with other sentences.
 * [onboarding]: a page of the onboarding, with its own first lines.
 */
@Composable
fun FitPractice(onboarding: Boolean = false, leave: () -> Unit) {
    val view = LocalView.current
    var lines by remember { mutableStateOf(if (onboarding) PracticeText.first else PracticeText.next()) }
    var line by remember { mutableIntStateOf(0) }
    var done by remember { mutableIntStateOf(0) }              // keys typed in this line
    var fit by remember { mutableStateOf(TouchFit()) }
    var finished by remember { mutableStateOf(false) }
    val current = lines[line]

    fun feel(kind: Int) = view.performHapticFeedback(kind)
    fun tapped(key: Char, at: Pt) {
        fit = fit.with(key, at, 2.0)
        feel(HapticFeedbackConstants.KEYBOARD_TAP)
        if (done + 1 < current.keys.size) { done += 1; return }
        if (line + 1 < lines.size) { line += 1; done = 0; return }
        finished = true
        Store.fitOffered = true
        Store.fitKeys = true
        Store.touchFit = fit
    }

    if (!onboarding) BackHandler(onBack = leave)
    Box(Modifier.fillMaxSize()) {
        if (!onboarding) GlowBackground(if (finished) 6 else line + 1)
        Column(Modifier.fillMaxSize().then(if (onboarding) Modifier else Modifier.statusBarsPadding())) {
            Row(Modifier.fillMaxWidth().padding(20.dp, 8.dp, 20.dp, 0.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    if (!onboarding) lines.indices.forEach { i ->                       // the onboarding has its own
                        val part = if (finished || i < line) 1f else if (i > line) 0f else done.toFloat() / current.keys.size
                        Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = .12f))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(part).clip(CircleShape).background(Signal))
                        }
                    }
                }
                if (!onboarding) CloseButton(leave)
                else if (!finished) T("건너뛰기", 15, Modifier.clip(CircleShape).clickable(onClick = leave).padding(10.dp, 8.dp), FontWeight.SemiBold, Color.White.copy(alpha = .6f))
                else Box(Modifier.size(36.dp))
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), Alignment.Center) {
                AnimatedContent(finished, label = "result") { f ->
                    if (f) Result(onboarding, fit, again = { lines = PracticeText.next(); line = 0; done = 0; finished = false }, leave)
                    else Prompt(onboarding && line == 0 && done == 0, current, current.keys[done].char)
                }
            }
            // As wide and as high on the screen as the real keyboard, so that the thumbs reach the same way.
            Box(Modifier.fillMaxWidth().background(Color(0xFF2B2B2B)).navigationBarsPadding().padding(top = 8.dp, bottom = 2.dp)) {
                AndroidView(factory = { LetterBoard(it) }, modifier = Modifier.fillMaxWidth().height(244.dp)) { board ->
                    board.look = LetterBoard.Look(hangul = current.hangul, target = if (finished) null else current.keys[done].key)
                    board.fit(if (finished) fit.offsets() else emptyMap())
                    board.onKey = { key, at ->
                        if (!finished) { if (key is Key.Char && at != null) tapped(key.c, at) else feel(HapticFeedbackConstants.VIRTUAL_KEY) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Prompt(first: Boolean, line: PracticeText.Line, at: Int) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (first) {
            T("키를 손에 맞춰 볼까요?", 28, weight = FontWeight.Bold, align = TextAlign.Center)
            T("두 줄만 쳐 보세요. 엄지가 실제로 닿는 자리에 맞춰 키 모양이 바뀌어요.", 15, Modifier.padding(bottom = 10.dp), color = Dim, align = TextAlign.Center)
        } else {
            T("평소처럼 편하게 쳐 보세요", 15, weight = FontWeight.Medium, color = Dim)
        }
        Text(buildAnnotatedString {
            line.text.forEachIndexed { i, c ->
                withStyle(SpanStyle(color = if (i < at) Mint else if (i == at) Color.White else Color.White.copy(alpha = .35f),
                                    textDecoration = if (i == at) TextDecoration.Underline else null)) { append(c) }
            }
        }, fontSize = if (first) 22.sp else 28.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        T("정확히 맞히려고 애쓰지 않아도 돼요.\n빗나간 자리까지 배우는 연습이에요.", 14, color = Dim, align = TextAlign.Center)
    }

@Composable
private fun Result(onboarding: Boolean, fit: TouchFit, again: () -> Unit, leave: () -> Unit) =
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Glyph(R.drawable.ic_check_circle, 48, tint = Mint)
        T("키를 손에 맞췄어요", 28, weight = FontWeight.Bold)
        T(if (onboarding) "키보드 오른쪽 위의 ‘가A’를 누르면 이 자판이 나와요. 쓰면서도 조금씩 더 맞춰 가요."
          else "${fit.taps / 2}번 누른 자리를 배웠어요. 한글과 영어에 똑같이 적용되고, 쓰면서도 조금씩 더 맞춰 가요.", 15, color = Dim, align = TextAlign.Center)
        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(12.dp)) {
            SignalButton("더 맞추기", Modifier.weight(1f), filled = false, onClick = again)
            SignalButton(if (onboarding) "다음" else "완료", Modifier.weight(1f), onClick = leave)
        }
    }

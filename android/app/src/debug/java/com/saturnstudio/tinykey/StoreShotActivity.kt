package com.saturnstudio.tinykey

import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.sin

/**
 * Debug builds only: the Play Store pictures, 1...6 (phone, 1080 x 1920) and 0 (feature graphic, 1024 x 500), made of the
 * app's own views. scripts/screenshots_android.sh captures them on an emulator; it puts example texts into the history.
 */
class StoreShotActivity : ComponentActivity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge()
        window.insetsController?.run {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
        val page = intent.getIntExtra("page", 1)
        val app = AppState(this) {}
        if (page == 6) {
            Store.usedElsewhere = true
            Store.fitOffered = true
            Store.clearHistory()
            val now = System.currentTimeMillis()
            fun said(text: String, seconds: Double, ms: Int, minutes: Int) = Store.add(Dictation(text, seconds, ms, now - minutes * 60_000L), byKeyboard = false)
            said("다음 주 발표 자료는 금요일까지 보내 드릴게요", 3.4, 830, 1500)
            said("Let's grab lunch at noon tomorrow.", 1.9, 610, 64)
            said("우유랑 계란, 사과 사 오기", 2.0, 620, 12)
            said("내일 오후 세 시에 팀 회의 잡아 줘", 2.6, 700, 1)
        }
        setContent { AppTheme { if (page == 0) FeatureGraphic() else StoreShot(page, app) } }
    }
}

private const val WIDTH = 393            // the phone in the picture, dp
private const val SCALE = .9f

@Composable
private fun StoreShot(page: Int, app: AppState) = Box(Modifier.fillMaxSize().clipToBounds()) {
    GlowBackground(page)
    val headline = when (page) {
        1 -> "말하면,\n글이 돼요"
        2 -> "목소리는 휴대폰을\n떠나지 않아요"
        3 -> "쓸수록 손에 맞는\n키보드"
        4 -> "어떤 앱에서든\n키보드만 바꾸면 끝"
        5 -> "한국어도 English도\n알아서 구분해요"
        else -> "받아쓴 글은\n다시 꺼내 쓰세요"
    }
    T(headline, 38, Modifier.fillMaxWidth().padding(top = 34.dp), FontWeight.Bold, align = TextAlign.Center)
    when (page) {
        1 -> typing(KeyboardFace.Look(Talk.State(Talk.Phase.LISTENING, level = .85, elapsed = 2.3), returnLabel = "보내기")) {
            Bubble("내일 몇 시에 만날까?", false)
            Bubble("세 시에 만나자", true)
            Bubble("좋아, 장소는?", false)
            Field("")
        }
        2 -> page {
            Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
                T("키보드를 켜기 전에,\n약속할게요", 30, Modifier.padding(top = 18.dp, bottom = 14.dp), FontWeight.Bold)
                FeatureRow(R.drawable.ic_memory, "목소리는 휴대폰을 떠나지 않아요", "녹음도 인식도 키보드 안에서 끝나요. 받아쓴 뒤에는 바로 지워요.")
                FeatureRow(R.drawable.ic_airplane, "인터넷 권한이 아예 없어요", "보내고 싶어도 보낼 수 없어요. 구독도 계정도 없고, 비행기 모드에서도 똑같이 받아써요.")
                FeatureRow(R.drawable.ic_keyboard, "무엇을 쳤는지 저장하지 않아요", "키를 맞추려고 누른 자리의 평균만 남겨요. 비밀번호 칸에서는 그것도 하지 않아요.")
            }
        }
        3 -> typing(KeyboardFace.Look(letters = true, returnLabel = "보내기", offsets = fitted().offsets()), 296) {
            Bubble("토요일에 한강 갈래?", true)
            Bubble("좋아! 몇 시에?", false)
            Field("두 시쯤 어때")
        }
        4 -> typing(KeyboardFace.Look(Talk.State(Talk.Phase.DONE))) {
            T("장 볼 것", 30, weight = FontWeight.Bold)
            T("우유, 계란, 사과, 그리고 커피 원두", 20)
            Row(verticalAlignment = Alignment.CenterVertically) { T("토요일 오전에 다녀오기", 20); Caret() }
            Spacer(Modifier.height(64.dp))
        }
        5 -> typing(KeyboardFace.Look(returnLabel = "보내기")) {
            Bubble("Let's grab lunch at noon.", true)
            Bubble("회의는 언제로 할까요?", false)
            Bubble("내일 오후 세 시에 회의 잡아 줘", true)
            Field("")
        }
        else -> page { Home(app) }
    }
}

/** The lower end of a phone: any app's screen above the real keyboard. It fades out toward the headline. */
@Composable
private fun typing(look: KeyboardFace.Look, keys: Int = 226, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize().padding(bottom = 22.dp), Alignment.BottomCenter) {
    val edge = RoundedCornerShape(bottomStart = 40.dp, bottomEnd = 40.dp)
    Box(
        Modifier.requiredSize(WIDTH.dp, 640.dp)
            .graphicsLayer { scaleX = SCALE; scaleY = SCALE; transformOrigin = TransformOrigin(.5f, 1f); compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent { drawContent(); drawRect(Brush.verticalGradient(.14f to Color.Transparent, .24f to Color.Black), blendMode = BlendMode.DstIn) }
            .clip(edge).background(Ink).border(5.dp, Color(0xFF4D4D4D), edge).padding(start = 5.dp, end = 5.dp, bottom = 5.dp),
        Alignment.BottomCenter,
    ) {
        Column {
            Column(Modifier.fillMaxWidth().weight(1f).padding(18.dp, 0.dp, 18.dp, 16.dp), Arrangement.spacedBy(13.dp, Alignment.Bottom), content = content)
            Keys(look, keys)
            Box(Modifier.fillMaxWidth().height(30.dp).background(Color(0xFF2B2B2B)), Alignment.Center) {
                Box(Modifier.size(120.dp, 4.dp).clip(CircleShape).background(Color.White.copy(alpha = .8f)))
            }
        }
    }
}

/** The upper end of a phone with a page of the app, running out of the picture. */
@Composable
private fun page(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().padding(top = 162.dp), Alignment.TopCenter) {
    val edge = RoundedCornerShape(topStart = 40.dp, topEnd = 40.dp)
    Column(
        Modifier.requiredHeight(660.dp).offset(y = 62.dp).width(WIDTH.dp).graphicsLayer { scaleX = SCALE; scaleY = SCALE; transformOrigin = TransformOrigin(.5f, 0f) }
            .clip(edge).background(Ink).border(5.dp, Color(0xFF4D4D4D), edge).padding(start = 5.dp, end = 5.dp, top = 5.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(40.dp)) {
            T("9:41", 15, Modifier.align(Alignment.CenterStart).padding(start = 26.dp), FontWeight.SemiBold)
            Box(Modifier.size(12.dp).align(Alignment.Center).clip(CircleShape).background(Color(0xFF2A2D33)))
        }
        content()
    }
}

@Composable
private fun Keys(look: KeyboardFace.Look, keys: Int) = Box(Modifier.fillMaxWidth().height(keys.dp).background(Color(0xFF2B2B2B)), Alignment.BottomCenter) {
    AndroidView(factory = { base ->
        val night = Configuration(base.resources.configuration).apply { uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES }
        KeyboardFace(base.createConfigurationContext(night), Idle).apply { show(look) }
    }, modifier = Modifier.fillMaxWidth().requiredHeight((keys + 56).dp).offset(y = (-28).dp))
}

private object Idle : KeyboardActions {
    override fun press() {}
    override fun arm(cancel: Boolean) {}
    override fun release(cancelled: Boolean) {}
    override fun nextLanguage() {}
    override fun nextKeyboard() {}
    override fun chooseKeyboard() {}
    override fun showLetters(on: Boolean) {}
    override fun key(key: Key, at: Pt?) {}
    override fun deleteRepeat(word: Boolean) {}
    override fun lockShift() {}
    override fun moveCursor(steps: Int) {}
    override fun togglePanel(panel: KeyboardFace.Panel) {}
    override fun pasteText(text: String) {}
    override fun saveClipAsMemo(item: ClipItem) {}
    override fun deleteClip(item: ClipItem) {}
    override fun clearClips() {}
    override fun openMemoManager() {}
    override fun acceptSuggestion(s: Suggestion) {}
    override fun forgetSuggestion(s: Suggestion) {}
    override fun dismissSuggestions() {}
}

@Composable
private fun Bubble(text: String, mine: Boolean) = Box(Modifier.fillMaxWidth(), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
    T(text, 19, Modifier.clip(RoundedCornerShape(22.dp)).background(if (mine) Signal else SolidColor(Color(0xFF2B2B2B))).padding(16.dp, 10.dp), color = if (mine) Ink else Color.White)
}

@Composable
private fun Field(text: String) = Row(Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(Ink2).border(1.dp, Line, CircleShape).padding(horizontal = 18.dp),
                                      verticalAlignment = Alignment.CenterVertically) { T(text, 19); Caret() }

@Composable
private fun Caret() = Box(Modifier.padding(start = 2.dp).size(2.dp, 24.dp).background(Mint))

/** A right thumb, as in App/DebugGallery.swift: everything lands low and to the right, more so far from the thumb. */
private fun fitted(): TouchFit {
    var fit = TouchFit()
    listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").forEachIndexed { r, row ->
        row.forEachIndexed { i, key -> repeat(40) { fit = fit.with(key, Pt(.34 - .055 * i, .3 * sin(i * .9 + r * 1.7))) } }
    }
    return fit
}

/** 512 x 250 dp. */
@Composable
private fun FeatureGraphic() = Box(Modifier.fillMaxSize()) {
    GlowBackground(1)
    Row(Modifier.fillMaxSize().padding(horizontal = 26.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        T("말하면,\n글이 돼요", 32, weight = FontWeight.Bold)
        AndroidView(factory = { TalkButton(it, radius = 26f).apply { state = Talk.State(Talk.Phase.LISTENING, level = .9, elapsed = 2.3) } }, modifier = Modifier.weight(1f).height(116.dp))
    }
}

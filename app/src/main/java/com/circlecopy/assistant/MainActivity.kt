package com.circlecopy.assistant

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.circlecopy.assistant.engine.OfflineOcrEngine
import com.circlecopy.assistant.model.CapturePayloadHolder
import com.circlecopy.assistant.service.CircleVoiceInteractionService
import com.circlecopy.assistant.service.NavBarAccessibilityService

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OfflineOcrEngine.prewarmAsync(this)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF8AB4F8),
                    onPrimary = Color(0xFF062E6F),
                    primaryContainer = Color(0xFF1E3A6E),
                    onPrimaryContainer = Color(0xFFD3E3FD),
                    secondaryContainer = Color(0xFF232A3B),
                    background = Color(0xFF0F131C),
                    surface = Color(0xFF181E2B)
                )
            ) {
                MainSetupScreen(activity = this)
            }
        }
    }
}

@Composable
private fun MainSetupScreen(activity: Activity) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isDefaultAssistant by remember { mutableStateOf(checkIsDefaultAssistant(context)) }
    var isVoiceServiceReady by remember { mutableStateOf(CircleVoiceInteractionService.isServiceReady) }
    var isA11yEnabled by remember { mutableStateOf(checkIsAccessibilityEnabled(context)) }
    var isHotspotOn by remember { mutableStateOf(NavBarAccessibilityService.isHotspotPrefEnabled(context)) }
    var showVisualBar by remember { mutableStateOf(NavBarAccessibilityService.isVisualHintEnabled(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isDefaultAssistant = checkIsDefaultAssistant(context)
                isVoiceServiceReady = CircleVoiceInteractionService.isServiceReady
                isA11yEnabled = checkIsAccessibilityEnabled(context)
                isHotspotOn = NavBarAccessibilityService.isHotspotPrefEnabled(context)
                showVisualBar = NavBarAccessibilityService.isVisualHintEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isAssistantReady = isDefaultAssistant || isVoiceServiceReady

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(15.dp)
        ) {
            HeroStatusBanner(
                isNativeReady = isAssistantReady,
                isBarTakeoverReady = isA11yEnabled && isHotspotOn
            )

            // 关键醒目排障卡：为什么长按小白条还会弹出谷歌自带的即圈即搜？
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF231D16)),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0x66F59E0B), RoundedCornerShape(22.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "长按小白条还是弹出谷歌自带圈搜？",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFDE68A)
                        )
                    }
                    Text(
                        text = "在 Android 14/15/16（Pixel / 三星 / 国际版系统）中，谷歌把「长按小白条」单独做成了一个写死包名的开关，不归默认数字助理管：\n" +
                            "• 【底角斜上滑】：由「默认数字助理（方案 A）」响应——你现在从屏幕左下角或右下角往中间斜上滑，弹出的就是本应用！\n" +
                            "• 【长按正中间小白条】：请先点下方按钮去系统手势设置里关掉谷歌的「即圈即搜 / 按住手柄进行搜索」，再开启下方的「小白条长按直接接管」即可彻底替换谷歌！",
                        fontSize = 12.5.sp,
                        lineHeight = 18.5.sp,
                        color = Color(0xFFFef3c7)
                    )
                    FilledTonalButton(
                        onClick = { openSystemGestureNavSettings(context) },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF3F2E18),
                            contentColor = Color(0xFFFCD34D)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("① 前往系统手势导航设置 → 关闭谷歌自带「即圈即搜」", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    }
                }
            }

            // 卡片 1：直接接管底部小白条长按（解决谷歌/国产系统锁死小白条）
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isA11yEnabled && isHotspotOn) Color(0xFF1B4D3E) else Color(0xFF1E3A6E)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isA11yEnabled && isHotspotOn) Icons.Rounded.CheckCircle else Icons.Rounded.TouchApp,
                                contentDescription = null,
                                tint = if (isA11yEnabled && isHotspotOn) Color(0xFF6DD58C) else Color(0xFF8AB4F8)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "底部小白条长按直接接管（推荐开启）",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = if (isA11yEnabled && isHotspotOn) {
                                    "已激活！现在长按屏幕底部小白条 0.3 秒即可唤起"
                                } else {
                                    "开启无障碍后自动接管底部小白条长按（不影响上滑回桌面）"
                                },
                                fontSize = 12.2.sp,
                                color = if (isA11yEnabled && isHotspotOn) Color(0xFF6DD58C) else Color(0xFF9AA7B8)
                            )
                        }
                    }

                    if (!isA11yEnabled) {
                        Button(
                            onClick = {
                                NavBarAccessibilityService.setHotspotPrefEnabled(context, true)
                                isHotspotOn = true
                                openAccessibilitySettings(context)
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("② 开启「即圈即复」无障碍以接管小白条长按", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        HorizontalDivider(color = Color(0xFF263042))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("启用底部小白条长按热区", fontSize = 14.sp, color = Color.White)
                                Text("上滑回桌面自动放行，按住 0.32 秒定格屏幕", fontSize = 11.8.sp, color = Color(0xFF94A3B8))
                            }
                            Switch(
                                checked = isHotspotOn,
                                onCheckedChange = {
                                    NavBarAccessibilityService.setHotspotPrefEnabled(context, it)
                                    isHotspotOn = it
                                }
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("显示蓝色半透明热区定位条", fontSize = 14.sp, color = Color.White)
                                Text("开启后可在屏幕最底部看到蓝色触发位置，确认后可关掉隐形", fontSize = 11.8.sp, color = Color(0xFF94A3B8))
                            }
                            Switch(
                                checked = showVisualBar,
                                onCheckedChange = {
                                    NavBarAccessibilityService.setVisualHintEnabled(context, it)
                                    showVisualBar = it
                                }
                            )
                        }
                    }
                }
            }

            // 卡片 2：方案 A 原生数字助理（底角斜向上滑 / 部分系统长按电源键触发）
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isAssistantReady) Color(0xFF1B4D3E) else Color(0xFF1E3A6E)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isAssistantReady) Icons.Rounded.CheckCircle else Icons.Rounded.Settings,
                                contentDescription = null,
                                tint = if (isAssistantReady) Color(0xFF6DD58C) else Color(0xFF8AB4F8)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "方案 A · 原生默认数字助理",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = if (isAssistantReady) {
                                    "已就绪（从屏幕左下/右下角斜向内上滑即可原生唤起）"
                                } else {
                                    "设为默认数字助理并开启【使用屏幕文本】与【使用屏幕截图】"
                                },
                                fontSize = 12.2.sp,
                                color = if (isAssistantReady) Color(0xFF6DD58C) else Color(0xFF9AA7B8)
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = { openAssistantSettings(context) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1.2f)
                        ) {
                            Text(if (isAssistantReady) "查看默认助理设置" else "去设为默认数字助理")
                        }

                        if (isAssistantReady) {
                            FilledTonalButton(
                                onClick = {
                                    if (!CircleVoiceInteractionService.triggerAssistSession()) {
                                        Toast.makeText(context, "系统正在绑定助理服务，请稍候再试", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("测试原生唤起")
                            }
                        }
                    }
                }
            }

            // 现场体验沙盒
            SandboxExperienceCard(
                onLaunchSandbox = { launchCurrentActivitySandbox(activity) }
            )

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun HeroStatusBanner(
    isNativeReady: Boolean,
    isBarTakeoverReady: Boolean
) {
    val active = isNativeReady || isBarTakeoverReady
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    colors = if (active) {
                        listOf(Color(0xFF174EA6), Color(0xFF1B5E4A))
                    } else {
                        listOf(Color(0xFF1F293D), Color(0xFF2A1F3D))
                    }
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = Color(0xFFA8C7FA),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "即圈即复 · CircleCopy",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
            }
            Text(
                text = when {
                    isBarTakeoverReady && isNativeReady ->
                        "✅ 小白条长按接管 + 原生数字助理双通道均已激活！请先关闭系统自带谷歌圈搜，即可长按小白条或底角斜上滑随时取词。"
                    isBarTakeoverReady ->
                        "✅ 底部小白条长按已接管！关闭系统手势设置里的谷歌自带圈搜后，长按小白条即可直接画圈复制。"
                    isNativeReady ->
                        "✅ 原生数字助理已就绪！可从屏幕底角斜向内上滑唤起；若需长按正中间小白条唤起，请一并开启下方小白条接管。"
                    else ->
                        "搭载「0延迟控件树 + 百度飞桨 PP-OCRv5 (RapidOCR C++)」纯离线双引擎画圈与分词复制。"
                },
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = Color(0xFFE2E8F0)
            )
        }
    }
}

@Composable
private fun SandboxExperienceCard(
    onLaunchSandbox: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    tint = Color(0xFF6DD58C),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "实测演练沙盒（免跳出 App 直接试手势）",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            Surface(
                color = Color(0xFF111621),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "【模拟禁复制卡片】顺丰速运 SF1689204511837 已揽收",
                        fontSize = 13.sp,
                        color = Color(0xFFE2E8F0)
                    )
                    Text(
                        text = "取件码：84-2-5019 ｜ 校验码 938410 ｜ 实付 ¥268.50",
                        fontSize = 12.5.sp,
                        color = Color(0xFF93C5FD)
                    )
                }
            }

            ComposeCanvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(14.dp))
            ) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color(0xFF283593), Color(0xFF6A1B9A))
                    ),
                    cornerRadius = CornerRadius(28f, 28f)
                )
                val paintTitle = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = 15.sp.toPx()
                    isFakeBoldText = true
                }
                val paintSub = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.rgb(224, 242, 254)
                    textSize = 12.5.sp.toPx()
                }
                drawContext.canvas.nativeCanvas.apply {
                    drawText("🖼️ 纯图片海报区（测试飞桨 PP-OCRv5 离线引擎）", 16.dp.toPx(), 34.dp.toPx(), paintTitle)
                    drawText("优惠券码：VIP2026CIRCLE  长按或画圈直接抠出", 16.dp.toPx(), 62.dp.toPx(), paintSub)
                }
            }

            Button(
                onClick = onLaunchSandbox,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2563EB),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("立即定格本页 · 体验画圈/涂抹与分词复制", fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun launchCurrentActivitySandbox(activity: Activity) {
    val root = activity.window?.decorView ?: return
    if (root.width <= 0 || root.height <= 0) return

    val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    root.draw(canvas)

    val sessionId = CapturePayloadHolder.publish(
        screenshot = bmp,
        treeBlocks = emptyList(),
        isSandboxDemo = true
    )

    activity.startActivity(
        Intent(activity, OverlayCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(OverlayCaptureActivity.EXTRA_SESSION_ID, sessionId)
        }
    )
    activity.overridePendingTransition(0, 0)
}

private fun checkIsDefaultAssistant(context: Context): Boolean {
    return try {
        val assistant = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
        val voiceService = Settings.Secure.getString(
            context.contentResolver,
            "voice_interaction_service"
        ).orEmpty()
        val pkg = context.packageName
        assistant.contains(pkg) || voiceService.contains(pkg)
    } catch (_: Throwable) {
        false
    }
}

private fun checkIsAccessibilityEnabled(context: Context): Boolean {
    if (NavBarAccessibilityService.isRunning) return true
    return try {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        enabledServices.contains(context.packageName)
    } catch (_: Throwable) {
        false
    }
}

private fun openSystemGestureNavSettings(context: Context) {
    val candidates = listOf(
        // Pixel / 原生 Android 14~16 系统导航模式页
        Intent("android.settings.NAVIGATION_MODE_SETTINGS"),
        Intent().setComponent(
            ComponentName(
                "com.android.settings",
                "com.android.settings.Settings\$GestureNavigationSettingsActivity"
            )
        ),
        // 三星 OneUI 导航条设置页
        Intent("com.samsung.settings.NAVIGATION_BAR_SETTINGS"),
        // 通用显示/系统设置兜底
        Intent(Settings.ACTION_DISPLAY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in candidates) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            Toast.makeText(
                context,
                "请在此处找到并关闭「即圈即搜 / 按住导航条搜索」",
                Toast.LENGTH_LONG
            ).show()
            return
        } catch (_: Throwable) {
        }
    }
}

private fun openAssistantSettings(context: Context) {
    val intents = listOf(
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS)
    )
    for (intent in intents) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        } catch (_: Throwable) {
        }
    }
}

private fun openAccessibilitySettings(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    } catch (_: Throwable) {
    }
}

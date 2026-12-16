package com.circlecopy.assistant

import android.app.Activity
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
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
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
    var expandRomTips by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isDefaultAssistant = checkIsDefaultAssistant(context)
                isVoiceServiceReady = CircleVoiceInteractionService.isServiceReady
                isA11yEnabled = checkIsAccessibilityEnabled(context)
                isHotspotOn = NavBarAccessibilityService.isHotspotPrefEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isReady = isDefaultAssistant || isVoiceServiceReady

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 顶部品牌标题与实时状态胶囊
            HeroStatusBanner(
                isNativeReady = isReady,
                isFallbackActive = isA11yEnabled && isHotspotOn
            )

            // 核心配置卡片：方案 A 原生数字助理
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
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isReady) Color(0xFF1B4D3E) else Color(0xFF1E3A6E)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isReady) Icons.Rounded.CheckCircle else Icons.Rounded.Settings,
                                contentDescription = null,
                                tint = if (isReady) Color(0xFF6DD58C) else Color(0xFF8AB4F8)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "方案 A · 原生系统默认数字助理",
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = if (isReady) "已设为默认数字助理，零后台悬浮窗" else "未设为默认数字助理（点击下方一键跳转）",
                                fontSize = 12.5.sp,
                                color = if (isReady) Color(0xFF6DD58C) else Color(0xFF9AA7B8)
                            )
                        }
                    }

                    Surface(
                        color = Color(0xFF111621),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "必看 3 步开启指南：",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF8AB4F8)
                            )
                            Text(
                                text = "1. 点击下方按钮，将「默认数字助理应用」选为【即圈即复】；\n" +
                                    "2. 在同一设置页打开【使用屏幕上的文本】和【使用屏幕截图】两个开关；\n" +
                                    "3. 在任意 App 界面长按底部小白条（或底角斜向上滑）即可定格圈选文字！",
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { openAssistantSettings(context) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1.2f)
                        ) {
                            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isReady) "检查助理设置" else "去设为默认助理", fontWeight = FontWeight.Bold)
                        }

                        if (isReady) {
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

                    // 各品牌手机触发手势提示折叠栏
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { expandRomTips = !expandRomTips }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "各品牌手机如何开启「长按小白条唤起助理」？",
                            fontSize = 12.5.sp,
                            color = Color(0xFF8AB4F8),
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (expandRomTips) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = Color(0xFF8AB4F8)
                        )
                    }

                    if (expandRomTips) {
                        Text(
                            text = "• Pixel / 原生安卓 / 三星 / 摩托罗拉：系统设置 → 导航模式 → 手势导航设置 → 开启「长按导航条唤起助理」或从底角斜向内滑。\n" +
                                "• 一加 / OPPO (ColorOS)：设置 → 系统与更新 → 系统导航方式 → 开启「手势指示条」长按助理或电源键0.5秒唤醒默认助手。\n" +
                                "• 小米 (澎湃OS) / vivo (OriginOS)：若系统将长按小白条写死给自带小爱/小V，可直接开启下方【国产 ROM 小白条兼容增强】一键接管！",
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
            }

            // 现场体验沙盒（同时测试原生文字 + 纯图片离线中文 OCR）
            SandboxExperienceCard(
                onLaunchSandbox = {
                    launchCurrentActivitySandbox(activity)
                }
            )

            // 可选卡片：国产定制 ROM 小白条长按兼容增强
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "可选 · 国产 ROM 小白条长按兼容兜底",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    Text(
                        text = "如果您的手机系统可以正常通过「方案 A」长按小白条唤起，无需开启此项。仅当手机厂商锁死了默认数字助理入口时，开启此开关可直接监听底部小白条长按并静默截屏取词（Android 11+）。",
                        fontSize = 12.2.sp,
                        lineHeight = 18.sp,
                        color = Color(0xFF94A3B8)
                    )

                    HorizontalDivider(color = Color(0xFF263042))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "启用底部小白条长按热区",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White
                            )
                            Text(
                                text = if (!isA11yEnabled) "需先授权无障碍服务"
                                else if (isHotspotOn) "正在监听底部小白条长按"
                                else "无障碍已就绪，热区已关闭",
                                fontSize = 12.sp,
                                color = if (isA11yEnabled && isHotspotOn) Color(0xFF6DD58C) else Color(0xFF94A3B8)
                            )
                        }

                        Switch(
                            checked = isA11yEnabled && isHotspotOn,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable && !isA11yEnabled) {
                                    NavBarAccessibilityService.setHotspotPrefEnabled(context, true)
                                    isHotspotOn = true
                                    openAccessibilitySettings(context)
                                } else {
                                    NavBarAccessibilityService.setHotspotPrefEnabled(context, wantEnable)
                                    isHotspotOn = wantEnable
                                }
                            }
                        )
                    }

                    if (!isA11yEnabled) {
                        OutlinedButton(
                            onClick = { openAccessibilitySettings(context) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("前往开启「即圈即复」无障碍服务")
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun HeroStatusBanner(
    isNativeReady: Boolean,
    isFallbackActive: Boolean
) {
    val active = isNativeReady || isFallbackActive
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
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.14f),
                shape = RoundedCornerShape(24.dp)
            )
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
                    isNativeReady -> "✅ 方案 A 原生数字助理已就绪！在任意应用长按底部小白条即可画圈/涂抹复制文字。"
                    isFallbackActive -> "✅ 小白条长按兼容增强已就绪！长按屏幕底部中央即可定格屏幕圈选文字。"
                    else -> "长按手机底部小白条定格当前屏幕，搭载「0延迟控件树 + 百度飞桨 PP-OCRv5 (RapidOCR C++)」双引擎画圈与分词复制。"
                },
                fontSize = 13.2.sp,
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

            // 模拟不可复制的订单文本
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

            // 纯 Canvas 自绘海报图像（无任何 TextView 节点，专门检验离线中文 OCR 能力！）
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

    CapturePayloadHolder.screenshot = bmp
    CapturePayloadHolder.treeBlocks = emptyList()
    CapturePayloadHolder.isSandboxDemo = true

    activity.startActivity(
        Intent(activity, OverlayCaptureActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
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

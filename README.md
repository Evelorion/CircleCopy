# 即圈即复 (CircleCopy)

> 在任意 Android 手机上实现类似 Google Pixel 原生 **Circle to Search（即圈即搜）** 的**长按底部小白条定格屏幕取词复制**体验。纯本地离线运行，无需 Root、无需联网、无需 Google Play 服务框架。

[![Release](https://img.shields.io/github/v/release/Evelorion/CircleCopy?color=blue&label=Download%20APK)](https://github.com/Evelorion/CircleCopy/releases/latest)
[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84)](https://github.com/Evelorion/CircleCopy)
[![OCR Engine](https://img.shields.io/badge/OCR-PaddleOCR%20PP--OCRv5%20%2B%20RapidOCR%20C%2B%2B-1A73E8)](https://github.com/PaddlePaddle/PaddleOCR)

---

## ✨ 核心特性

- **原生系统级触发（方案 A · `VoiceInteractionService`）**
  - 注册为 Android 系统**默认数字助理应用（Digital Assistant）**，零后台常驻悬浮窗，在任意 App 界面**长按底部小白条**（或底角斜向上滑）即可瞬间定格当前屏幕。
- **0 延迟控件树 + 百度飞桨 `PP-OCRv5` 双引擎智能融合**
  - **第一层（0ms 零错字）**：直接解析系统注入的 `AssistStructure` 屏幕控件树，瞬间框出所有原生文本与精确坐标。
  - **第二层（百毫秒级图片识屏）**：基于 **RapidOCR C++ Native (`OpenCV-mobile` + `ONNX Runtime C++`)** 运行百度飞桨最新 **`PP-OCRv5_mobile`** 端侧检测与识别模型（内置 18,383 字符大词表，支持简繁中文、英文、数字、货币金额符号、日韩文等），轻松提取海报图片、视频字幕、游戏画面及禁止复制界面中的文字。
  - 支持后台静默预热 ONNX 会话、广色域/硬件位图 (`HARDWARE` / `RGBA_F16`) 自动转换，以及顶部一键切换 `双引擎融合 / 仅控件 / 仅OCR`。
- **3 种直觉选字手势 + 大爆炸分词抠取**
  - **画圈圈选**：手指画圈包围一片区域，自动选中圈内所有文字块。
  - **荧光笔涂抹**：手指划过单行或多行文字实时高亮命中，配合细腻分段触觉反馈。
  - **轻点单选 / 多处跳选**：点选任意文本块自由组合。
  - **分词抠取抽屉**：底部抽屉支持「自由编辑」与「分词抠取」双模式，自动将整段文字切分为**快递单号、验证码、金额、网址与短词胶囊**，点选即可精准拼接复制。
- **国产定制 ROM 兼容兜底**
  - 针对部分将“长按小白条唤起默认助理”锁死给自带语音助手的深度定制系统，内置可选的 Android 11+ 无障碍底部小白条长按监听与静默截屏兜底开关（默认关闭）。

---

## 📥 下载与手机 3 步配置

1. 前往 [**GitHub Releases**](https://github.com/Evelorion/CircleCopy/releases/latest) 下载最新的 `CircleCopy-v1.2.1-ppocrv5-release.apk` 安装到手机。
2. 打开「即圈即复」，点击首页 **「去设为默认助理」**，将系统的**默认数字助理应用**选为 **【即圈即复】**。
3. **重要**：在默认数字助理设置页中，同时开启 **「使用屏幕上的文本」** 和 **「使用屏幕截图」** 两个开关。
   - 之后在任何应用界面**长按手机底部小白条**即可定格画圈复制！（也可直接在 App 首页点击 **「实测演练沙盒」** 立即体验手势与离线图片 OCR）。

---

## 🛠️ 本地构建

环境要求：**JDK 17** + **Android SDK 36**。

```bash
git clone https://github.com/Evelorion/CircleCopy.git
cd CircleCopy
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

生成的 APK 位于 `app/build/outputs/apk/release/app-release.apk`。

---

## 🙏 致谢

- 端侧 OCR 检测与识别模型来自 [PaddlePaddle/PaddleOCR (PP-OCRv5_mobile)](https://github.com/PaddlePaddle/PaddleOCR)
- Android C++ ONNX Runtime 推理封装参考自 [RapidAI/RapidOcrAndroidOnnx](https://github.com/RapidAI/RapidOcrAndroidOnnx)

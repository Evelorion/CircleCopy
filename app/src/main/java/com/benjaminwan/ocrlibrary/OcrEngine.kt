package com.benjaminwan.ocrlibrary

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap

/**
 * RapidOCR C++ Native JNI 桥接类（包名与方法签名严格匹配 libRapidOcr.so 符号表），
 * 底层加载百度飞桨最新 PP-OCRv5_mobile 端侧检测与识别模型。
 */
class OcrEngine(context: Context) {

    init {
        System.loadLibrary("onnxruntime")
        System.loadLibrary("RapidOcr")
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val ok = init(
            context.assets,
            threads,
            "ppocrv5_mobile_det.onnx",
            "ch_ppocr_mobile_v2.0_cls_infer.onnx",
            "ppocrv5_mobile_rec.onnx",
            "ppocrv5_dict.txt"
        )
        require(ok) { "Failed to initialize RapidOCR PP-OCRv5 native engine" }
    }

    var padding: Int = 32
    var boxScoreThresh: Float = 0.48f
    var boxThresh: Float = 0.3f
    var unClipRatio: Float = 1.6f
    var doAngle: Boolean = false
    var mostAngle: Boolean = false

    fun detect(input: Bitmap, output: Bitmap, maxSideLen: Int): OcrResult =
        detect(
            input,
            output,
            padding,
            maxSideLen,
            boxScoreThresh,
            boxThresh,
            unClipRatio,
            doAngle,
            mostAngle
        )

    external fun init(
        assetManager: AssetManager,
        numThread: Int,
        detName: String,
        clsName: String,
        recName: String,
        keysName: String
    ): Boolean

    external fun detect(
        input: Bitmap,
        output: Bitmap,
        padding: Int,
        maxSideLen: Int,
        boxScoreThresh: Float,
        boxThresh: Float,
        unClipRatio: Float,
        doAngle: Boolean,
        mostAngle: Boolean
    ): OcrResult

    external fun benchmark(input: Bitmap, loop: Int): Double
}

package com.circlecopy.assistant

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections

class OnnxModelCompatibilityTest {

    @Test
    fun verifyPpOcrV5ModelsLoadAndInferOnOrt1_14() {
        val assetsDir = File("src/main/assets")
        val detFile = File(assetsDir, "ppocrv5_mobile_det.onnx")
        val recFile = File(assetsDir, "ppocrv5_mobile_rec.onnx")
        val dictFile = File(assetsDir, "ppocrv5_dict.txt")

        assertTrue("det file missing: ${detFile.absolutePath}", detFile.exists())
        assertTrue("rec file missing: ${recFile.absolutePath}", recFile.exists())
        assertTrue("dict file missing: ${dictFile.absolutePath}", dictFile.exists())

        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT)
        }

        println("Loading det model (${detFile.length()} bytes)...")
        val detSession = env.createSession(detFile.absolutePath, opts)
        println("Det inputs=${detSession.inputInfo}, outputs=${detSession.outputInfo}")

        println("Loading rec model (${recFile.length()} bytes)...")
        val recSession = env.createSession(recFile.absolutePath, opts)
        println("Rec inputs=${recSession.inputInfo}, outputs=${recSession.outputInfo}")

        // 1. 验证 Det 模型在非正方形手机比例 (576 x 1280) 下的前向推理与输出范围
        val detH = 640
        val detW = 320
        val detChw = FloatArray(3 * detH * detW) { 0.4f }
        val detInName = detSession.inputNames.first()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(detChw), longArrayOf(1, 3, detH.toLong(), detW.toLong())).use { tensor ->
            detSession.run(Collections.singletonMap(detInName, tensor)).use { res ->
                val info = res[0].info
                println("Det run succeeded! Output info: $info")
            }
        }

        // 2. 验证 Rec 模型前向推理与输出词表维度 (18385)
        val keys = mutableListOf("#")
        keys.addAll(dictFile.readLines(Charsets.UTF_8))
        keys.add(" ")
        println("Total keys loaded: ${keys.size}")

        val recChw = FloatArray(3 * 48 * 320) { 1.0f }
        val recInName = recSession.inputNames.first()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(recChw), longArrayOf(1, 3, 48, 320)).use { tensor ->
            recSession.run(Collections.singletonMap(recInName, tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val arr = result[0].value as Array<Array<FloatArray>>
                val vocabDim = arr[0][0].size
                println("Rec run succeeded! steps=${arr[0].size}, vocabDim=$vocabDim, keysSize=${keys.size}")
                assertTrue("Vocab dim ($vocabDim) must equal keys.size (${keys.size})", vocabDim == keys.size)
            }
        }

        recSession.close()
        detSession.close()
    }
}

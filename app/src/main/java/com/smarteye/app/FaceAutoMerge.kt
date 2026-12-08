package com.smarteye.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** CPU inference after the session. Vectors never leave memory. */
object FaceAutoMerge {
    data class Result(val clusters: List<FaceMergeLogic.Cluster>,val usable: Int,val total: Int,val diagnostics: List<Triple<Int,Int,String>>)
    fun analyze(context: Context, raw: List<JSONObject>, dir: File, progress: (String)->Unit): Result {
        val model=context.assets.open("mobilefacenet.tflite").use { it.readBytes() }
        val buffer=ByteBuffer.allocateDirect(model.size).order(ByteOrder.nativeOrder()).apply { put(model);rewind() }
        val tracks=mutableListOf<FaceMergeLogic.Track>()
        val diagnostics=mutableListOf<Triple<Int,Int,String>>()
        Interpreter(buffer, Interpreter.Options().setNumThreads(2)).use { engine ->
            engine.allocateTensors()
            check(engine.inputTensorCount==1 && engine.outputTensorCount==1 &&
                engine.getInputTensor(0).shape().contentEquals(intArrayOf(1,112,112,3)) &&
                engine.getOutputTensor(0).shape().contentEquals(intArrayOf(1,192)) &&
                engine.getInputTensor(0).dataType()==DataType.FLOAT32 && engine.getOutputTensor(0).dataType()==DataType.FLOAT32) { "Unexpected MobileFaceNet model format" }
            val input=ByteBuffer.allocateDirect(112*112*3*4).order(ByteOrder.nativeOrder())
            val pixels=IntArray(112*112)
            for((index,p) in raw.withIndex()) {
                if(Thread.currentThread().isInterrupted) throw InterruptedException()
                progress("Comparing face samples: ${index+1} / ${raw.size} tracks")
                val vectors=mutableListOf<FloatArray>()
                val chips=p.optJSONArray("faceCandidates")
                for(i in 0 until minOf(chips?.length()?:0,4)) {
                    val chip=chips!!.getJSONObject(i)
                    val name=chip.optString("file")
                    if(!name.matches(Regex("compare_[0-9]+_[0-9]+\\.jpg"))) continue
                    val bmp=BitmapFactory.decodeFile(File(dir,name).absolutePath) ?: continue
                    val resized=Bitmap.createScaledBitmap(bmp,112,112,true)
                    try {
                        resized.getPixels(pixels,0,112,0,0,112,112)
                        input.clear()
                        for(c in pixels) { input.putFloat((((c shr 16) and 255)-127.5f)/128f); input.putFloat((((c shr 8) and 255)-127.5f)/128f); input.putFloat(((c and 255)-127.5f)/128f) }
                        input.rewind()
                        val out=Array(1){FloatArray(192)}
                        engine.run(input,out)
                        val v=out[0]; val norm=sqrt(v.sumOf { it.toDouble()*it })
                        if(norm.isFinite() && norm>1e-8) vectors.add(FloatArray(v.size){ (v[it]/norm).toFloat() })
                    } finally { if(resized!==bmp) resized.recycle();bmp.recycle() }
                }
                val samples=p.optJSONArray("samples")
                val times=LongArray(samples?.length()?:0){ samples!!.getJSONArray(it).getLong(0) }.distinct().sorted().toLongArray()
                if(vectors.isNotEmpty() && times.isNotEmpty()) tracks.add(FaceMergeLogic.Track(p.getInt("id"),times,vectors))
                else diagnostics.add(Triple(p.getInt("id"),p.getInt("id"),"Face pass: no usable comparison crops or timestamps"))
            }
        }
        val clusters=FaceMergeLogic.cluster(tracks,{a,b,reason -> if(diagnostics.size<20000) diagnostics.add(Triple(a,b,reason)) }){done,total -> progress("Checking compatible tracks: $done / $total")}
        return Result(clusters,tracks.size,raw.size,diagnostics)
    }
}

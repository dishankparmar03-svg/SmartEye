package com.smarteye.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.facedetector.FaceDetector
import java.io.File

/** Offline second pass. Reuses existing detectors on their normal executor; never triggers alerts. */
object DeepVideoScan {
    fun run(context: Context, uri: Uri, detector: ObjectDetector, faces: FaceDetector?, dir: File,
            endMs: Long, cancelled: () -> Boolean, progress: (String) -> Unit): File {
        val retriever=MediaMetadataRetriever()
        try {
            retriever.setDataSource(context,uri)
            fun meta(key:Int)=retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
            val duration=meta(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val limit=minOf(duration, endMs.takeIf{it>0} ?: duration)
            check(limit>0) { "Video duration unavailable" }
            val w=meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt().coerceAtLeast(1)
            val h=meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt().coerceAtLeast(1)
            val rotation=meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt()
            val displayW=if(rotation%180!=0)h else w
            val displayH=if(rotation%180!=0)w else h
            val scale=minOf(1.0,1600.0/maxOf(displayW,displayH))
            val tw=(displayW*scale).toInt().coerceAtLeast(1); val th=(displayH*scale).toInt().coerceAtLeast(1)
            val step=250L
            val tracker=PersonTracker()
            var ok=0;var failed=0;var t=0L
            while(t<limit) {
                if(cancelled()) throw InterruptedException("Deep analysis cancelled")
                progress("Deep scan: ${t/1000}s / ${limit/1000}s · $ok frames")
                val frame=if(Build.VERSION.SDK_INT>=27) retriever.getScaledFrameAtTime(t*1000,MediaMetadataRetriever.OPTION_CLOSEST,tw,th)
                    else retriever.getFrameAtTime(t*1000,MediaMetadataRetriever.OPTION_CLOSEST)
                if(frame!=null) {
                    var bmp=frame
                    try {
                        // Some decoders expose coded orientation rather than display orientation.
                        if(rotation%180!=0 && (bmp.width>bmp.height)!=(displayW>displayH)) {
                            bmp=Bitmap.createBitmap(frame,0,0,frame.width,frame.height,Matrix().apply{postRotate(rotation.toFloat())},true)
                        }
                        if(maxOf(bmp.width,bmp.height)>1600) {
                            val f=1600f/maxOf(bmp.width,bmp.height)
                            val small=Bitmap.createScaledBitmap(bmp,(bmp.width*f).toInt().coerceAtLeast(1),(bmp.height*f).toInt().coerceAtLeast(1),true)
                            if(bmp!==frame && bmp!==small) bmp.recycle()
                            bmp=small
                        }
                        val image=BitmapImageBuilder(bmp).build()
                        try {
                            val result=detector.detect(image)
                            val fr=faces?.detect(image)
                            tracker.update(result,fr,bmp,t,deep=true) { head ->
                                val hi=BitmapImageBuilder(head).build()
                                try { faces?.detect(hi) } finally { hi.close() }
                            }
                            ok++
                        } finally { image.close() }
                    } finally { if(bmp!==frame) bmp.recycle();frame.recycle() }
                } else failed++
                t+=step
            }
            check(ok>0 && ok>=failed) { "Too many video frames could not be decoded" }
            if(cancelled()) throw InterruptedException("Deep analysis cancelled")
            return tracker.save(dir,"Deep scan: $ok decoded samples, $failed missing; 250 ms requested interval, up to 1600 px; analysed ${limit} ms. Playback raw data preserved separately.", endMs = limit)
        } finally { retriever.release() }
    }
}

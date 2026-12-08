package com.smarteye.app

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult
import com.google.mediapipe.tasks.vision.facedetector.FaceDetectorResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

// Session-local motion and coarse clothing-colour matching; no face matching.
class PersonTracker {
    data class Track(val id: Int, var box: RectF, val first: Long, var last: Long,
        var frames: Int = 0, var faceSamples: Int = 0, var forward: Int = 0,
        var phoneSamples: Int = 0, var face: Bitmap? = null, var quality: Float = 0f,
        var phoneBefore: Boolean = false, var vx: Float = 0f, var vy: Float = 0f,
        var appearance: FloatArray? = null, var lastFaceRetry: Long = -10000L, val samples: MutableList<Sample> = mutableListOf(),
        val faceCandidates: MutableList<FaceCandidate> = mutableListOf())
    data class FaceCandidate(val ms: Long, val quality: Float, val bitmap: Bitmap)
    data class Sample(val ms: Long, val phone: Boolean, var orientation: Int = -1, val box: FloatArray = floatArrayOf())
    data class Label(val box: RectF, val text: String)
    private val tracks = mutableListOf<Track>()
    private val events = JSONArray()
    private val frameCounts = JSONArray()
    var currentOrientation: Float? = null
        private set
    var assessedCount = 0
        private set
    var detectedCount = 0
        private set
    // Pixel coordinates, normalized by the detected face rather than the frame.
    private fun recordOrientation(t: Track, box: RectF, points: List<Pair<Float,Float>>, confidence: Float) {
        val sample = t.samples.lastOrNull() ?: return
        if (sample.orientation >= 0 || points.size < 6 || confidence < .5f || box.width() < 16f || box.height() < 16f) return
        if (points.take(6).any { !it.first.isFinite() || !it.second.isFinite() }) return
        val eyeX = abs(points[0].first - points[1].first)
        val eyeY = abs(points[0].second - points[1].second)
        val earSpan = abs(points[4].first - points[5].first)
        if (eyeX < maxOf(3f, box.width() * .10f) || earSpan < maxOf(5f, box.width() * .18f)) return
        val noseOffset = abs(points[2].first - (points[4].first + points[5].first) / 2f) / earSpan
        val eyeToNose = points[2].second - (points[0].second + points[1].second) / 2f
        val forward = noseOffset < .30f && eyeY / eyeX < .40f && eyeToNose / box.height() > .035f
        sample.orientation = if (forward) 1 else 0
        t.faceSamples++
        if (forward) t.forward++
    }
    private var lastTargetedScan = -10000L
    private fun iou(a: RectF, b: RectF): Float {
        val area = (minOf(a.right,b.right)-maxOf(a.left,b.left)).coerceAtLeast(0f) *
            (minOf(a.bottom,b.bottom)-maxOf(a.top,b.top)).coerceAtLeast(0f)
        return area / (a.width()*a.height()+b.width()*b.height()-area).coerceAtLeast(1f)
    }
    private fun event(t: Long, id: Int, name: String) {
        if (events.length() < 20000) events.put(JSONObject().put("ms",t).put("id",id).put("event",name))
    }
    // Coarse upper/lower clothing histogram, deliberately excluding the head.
    private fun clothing(bitmap: Bitmap, box: RectF): FloatArray? {
        if (box.width() < 20 || box.height() < 35) return null
        val hist = FloatArray(128)
        val hsv = FloatArray(3)
        for (band in 0..1) {
            for (iy in 0 until 10) for (ix in 0 until 8) {
                val x = (box.left + box.width() * (.22f + .56f * (ix+.5f)/8f)).toInt()
                val y = (box.top + box.height() * (.30f + band*.30f + .23f*(iy+.5f)/10f)).toInt()
                if (x !in 0 until bitmap.width || y !in 0 until bitmap.height) continue
                android.graphics.Color.colorToHSV(bitmap.getPixel(x,y), hsv)
                val bin = if (hsv[1] < .20f) (hsv[2]*7).toInt().coerceIn(0,7)
                    else 8 + (hsv[0]/30).toInt().coerceIn(0,11)*4 + (hsv[2]*4).toInt().coerceIn(0,3)
                hist[band*64+bin]++
            }
            val total = (0 until 64).sumOf { hist[band*64+it].toDouble() }.toFloat()
            if (total < 40f) return null
            for (i in 0 until 64) hist[band*64+i] /= total
        }
        return hist
    }
    private fun similarity(a: FloatArray?, b: FloatArray?): Float {
        if (a == null || b == null) return -1f
        return a.indices.sumOf { minOf(a[it],b[it]).toDouble() }.toFloat()/2f
    }
    private fun predicted(t: Track, time: Long): RectF {
        val dt = ((time-t.last).coerceIn(0L,1500L))/1000f
        return RectF(t.box).apply { offset(t.vx*dt,t.vy*dt) }
    }
    private fun distance(a: RectF,b: RectF): Float {
        val dx = (a.centerX()-b.centerX()) / maxOf(1f,a.width(),b.width())
        val dy = (a.centerY()-b.centerY()) / maxOf(1f,a.height(),b.height())
        return kotlin.math.sqrt(dx*dx+dy*dy)
    }
    private data class Match(val index: Int,val track: Track,val score: Float)
    fun update(result: ObjectDetectorResult, faces: FaceDetectorResult?, bitmap: Bitmap, time: Long,
        deep: Boolean = false, detectHead: ((Bitmap) -> FaceDetectorResult?)? = null): List<Label> {
        val people = result.detections().filter { it.categories().firstOrNull()?.categoryName() == "person" }.map { RectF(it.boundingBox()) }
        frameCounts.put(JSONArray().put(time).put(people.size))
        val phones = result.detections().filter { it.categories().firstOrNull()?.categoryName() == "cell phone" }.map { it.boundingBox() }
        val appearances = people.map { clothing(bitmap,it) }
        val matched = arrayOfNulls<Track>(people.size)
        val usedTracks = mutableSetOf<Int>()
        val recent = tracks.filter { time-it.last in 0L..6000L }
        val candidates = mutableListOf<Match>()
        for ((i,box) in people.withIndex()) for (t in recent) {
            val predicted = predicted(t,time)
            val overlap = iou(predicted,box)
            val dist = distance(predicted,box)
            val app = similarity(t.appearance,appearances[i])
            val gap = time-t.last
            if (gap > 2200L && (app < .70f || dist > 1.4f)) continue
            if (overlap < .08f && dist > .85f) continue
            if (app >= 0f && app < .27f && overlap < .65f) continue
            val score = .45f*overlap + .35f*(1f-dist/1.5f).coerceIn(0f,1f) + .20f*app.coerceAtLeast(.4f)
            if (score >= .25f) candidates.add(Match(i,t,score))
        }
        // Match highest-scoring pairs first, independent of detector output order.
        for (m in candidates.sortedByDescending { it.score }) {
            if (matched[m.index] == null && usedTracks.add(m.track.id)) matched[m.index] = m.track
        }
        // Recover recently lost tracks using clothing only when both sides have a clear best match.
        val lost = tracks.filter { time-it.last in 2200L..45000L && it.id !in usedTracks }
        val recovery = mutableListOf<Match>()
        for (i in people.indices) if (matched[i] == null) for (t in lost) {
            val app = similarity(t.appearance,appearances[i])
            if (app >= .72f) recovery.add(Match(i,t,app))
        }
        for (m in recovery.sortedByDescending { it.score }) {
            if (matched[m.index] != null || m.track.id in usedTracks || m.score < .86f) continue
            val otherTrack = recovery.filter { it.index == m.index && it.track.id != m.track.id }.maxOfOrNull { it.score } ?: 0f
            val otherPerson = recovery.filter { it.track.id == m.track.id && it.index != m.index }.maxOfOrNull { it.score } ?: 0f
            // Also reject lookalikes among currently visible people.
            val visibleAlternative = people.indices.filter { it != m.index }.maxOfOrNull { similarity(m.track.appearance, appearances[it]) } ?: 0f
            if (m.score-maxOf(otherTrack,otherPerson,visibleAlternative) < .10f) continue
            matched[m.index] = m.track; usedTracks.add(m.track.id)
            event(time,m.track.id,"Possible track recovered (clothing match)")
        }
        val assignments = mutableListOf<Track>()
        for ((i,box) in people.withIndex()) {
            val track = matched[i] ?: Track(tracks.size+1,box,time,time).also { tracks.add(it); event(time,it.id,"Track started") }
            val elapsed = time-track.last
            if (elapsed in 1L..2200L) {
                val dt = elapsed/1000f
                track.vx = .55f*track.vx + .45f*(box.centerX()-track.box.centerX())/dt
                track.vy = .55f*track.vy + .45f*(box.centerY()-track.box.centerY())/dt
            } else { track.vx=0f; track.vy=0f; track.phoneBefore=false }
            val app = appearances[i]
            // Avoid learning clothing from heavily overlapping person boxes.
            if (app != null && people.indices.none { it != i && iou(box,people[it]) > .25f }) {
                val old = track.appearance
                if (old == null) track.appearance=app
                else if (similarity(old,app) >= .55f) for (j in old.indices) old[j]=.85f*old[j]+.15f*app[j]
            }
            track.box=box; track.last=time; track.frames++; assignments.add(track)
        }
        // Only assign a phone when exactly one person box contains its centre.
        val phoneOwners = phones.mapNotNull { p -> assignments.filter { it.box.contains(p.centerX(),p.centerY()) }.singleOrNull()?.id }.toSet()
        for (track in assignments) {
            val phone = track.id in phoneOwners
            if (phone) track.phoneSamples++
            if (phone && !track.phoneBefore) event(time,track.id,"Phone candidate detected")
            track.phoneBefore = phone
            track.samples.add(Sample(time, phone, box = floatArrayOf(track.box.centerX()/bitmap.width, track.box.centerY()/bitmap.height, track.box.width()/bitmap.width, track.box.height()/bitmap.height)))
        }
        val used = mutableSetOf<Int>()
        for (face in faces?.detections().orEmpty()) {
            val b = face.boundingBox()
            val t = faceOwner(b, assignments) ?: continue
            // A second candidate may improve the photo, but not add a second score sample.
            val eyes = face.keypoints().orElse(emptyList()).take(2).map { it.x()*bitmap.width to it.y()*bitmap.height }
            considerPhoto(t, bitmap, b, face.categories().maxOfOrNull { it.score() } ?: .5f, time, eyes)
            if (!used.add(t.id)) continue
            recordOrientation(t, b, face.keypoints().orElse(emptyList()).map { it.x()*bitmap.width to it.y()*bitmap.height }, face.categories().maxOfOrNull { it.score() } ?: .5f)
        }
        // Fair, bounded retries for unassessed tracks, including live playback.
        if (detectHead != null && time - lastTargetedScan >= 250L) {
            val targets = assignments.filter {
                (it.face == null || it.quality < .65f || it.samples.lastOrNull()?.orientation == -1) && time - it.lastFaceRetry >= (if(deep) 250L else 600L) &&
                    it.box.width() >= 18f && it.box.height() >= 28f
            }.sortedWith(compareBy<Track> { it.lastFaceRetry }.thenBy { it.quality }).take(if(deep) 6 else 2)
            for (target in targets) {
                lastTargetedScan = time
                target.lastFaceRetry = time
                try {
                    val b = target.box
                    val left = kotlin.math.floor(b.left - b.width()*.08f).toInt().coerceIn(0, bitmap.width-1)
                    val top = kotlin.math.floor(b.top - b.height()*.06f).toInt().coerceIn(0, bitmap.height-1)
                    val right = kotlin.math.ceil(b.right + b.width()*.08f).toInt().coerceIn(left+1, bitmap.width)
                    val bottom = kotlin.math.ceil(b.top + b.height()*.52f).toInt().coerceIn(top+1, bitmap.height)
                    if (right-left >= 18 && bottom-top >= 18) {
                        val roi = Bitmap.createBitmap(bitmap, left, top, right-left, bottom-top)
                        val localFaces = detectHead(roi)?.detections().orEmpty()
                        // Reproject the local face box to the original frame. Never save a
                        // guessed head rectangle or a face assigned to a different track.
                        val candidates = localFaces.mapNotNull { f ->
                            val local = f.boundingBox()
                            val box = RectF(local).apply { offset(left.toFloat(), top.toFloat()) }
                            val confidence = f.categories().maxOfOrNull { it.score() } ?: .5f
                            if (faceOwner(box, assignments)?.id == target.id && confidence >= .55f)
                                Triple(box, confidence, f.keypoints().orElse(emptyList()).map { it.x()*roi.width+left to it.y()*roi.height+top }) else null
                        }
                        // If two faces plausibly belong to this box, leave the photo unchanged.
                        candidates.singleOrNull()?.let { (box, confidence, eyes) ->
                            considerPhoto(target, bitmap, box, confidence, time, eyes.take(2))
                            recordOrientation(target, box, eyes, confidence)
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.w("SmartEye", "Targeted face scan failed", e)
                }
            }
        }
        val valid = assignments.mapNotNull { it.samples.lastOrNull()?.orientation?.takeIf { o -> o >= 0 } }
        assessedCount = valid.size
        detectedCount = assignments.size
        currentOrientation = if(valid.isEmpty()) null else 100f * valid.count{it==1} / valid.size
        return assignments.map { Label(RectF(it.box),"Person ${it.id}") }
    }
    private fun faceOwner(b: RectF, assignments: List<Track>): Track? {
        val ranked = assignments.filter { it.box.contains(b.centerX(), b.centerY()) &&
            b.centerY() < it.box.top + it.box.height()*.48f &&
            b.width() <= it.box.width()*1.15f && b.height() <= it.box.height()*.7f }
            .map { t -> t to (abs(b.centerX()-t.box.centerX())/t.box.width().coerceAtLeast(1f) +
                abs(b.centerY()-(t.box.top+t.box.height()*.15f))/t.box.height().coerceAtLeast(1f)) }
            .sortedBy { it.second }
        val best = ranked.firstOrNull() ?: return null
        if (ranked.size > 1 && ranked[1].second-best.second < .12f) return null
        return best.first
    }

    /** Score actual detected face pixels, not the padded crop or its background.
     * Quality is bounded 0..1 and size saturates, so a huge blurred face cannot
     * win merely because of its area. No synthetic sharpening or face generation.
     */
    private fun considerPhoto(t: Track, bitmap: Bitmap, b: RectF, confidence: Float, time: Long, eyes: List<Pair<Float,Float>>) {
        if (b.width() < 12f || b.height() < 12f || !b.width().isFinite() || !b.height().isFinite()) return
        val x = kotlin.math.floor(b.left).toInt().coerceIn(0,bitmap.width-1)
        val y = kotlin.math.floor(b.top).toInt().coerceIn(0,bitmap.height-1)
        val r = kotlin.math.ceil(b.right).toInt().coerceIn(x+1,bitmap.width)
        val bottom = kotlin.math.ceil(b.bottom).toInt().coerceIn(y+1,bitmap.height)
        val w = r-x; val h = bottom-y
        if (w < 12 || h < 12) return
        val coverage = (w.toFloat()*h / (b.width()*b.height())).coerceIn(0f,1f)
        if (coverage < .65f) return
        val core = Bitmap.createBitmap(bitmap,x,y,w,h)
        val sw = minOf(w,64); val sh = minOf(h,64)
        val small = Bitmap.createScaledBitmap(core,sw,sh,true)
        val pixels = IntArray(sw*sh)
        small.getPixels(pixels,0,sw,0,0,sw,sh)
        val gray = IntArray(pixels.size) { i ->
            val c=pixels[i]; (((c shr 16) and 255)*3+((c shr 8) and 255)*6+(c and 255))/10
        }
        // Mean absolute Laplacian inside the face; normalized by local contrast.
        var sum=0.0; var sq=0.0; var lap=0.0; var n=0
        val mx=maxOf(1,sw/8); val my=maxOf(1,sh/8)
        for (yy in my until sh-my) for (xx in mx until sw-mx) {
            val i=yy*sw+xx; val v=gray[i]
            sum+=v; sq+=v.toDouble()*v
            lap+=abs(4*v-gray[i-1]-gray[i+1]-gray[i-sw]-gray[i+sw]); n++
        }
        if (n == 0) return
        val mean=sum/n
        val contrast=kotlin.math.sqrt((sq/n-mean*mean).coerceAtLeast(0.0))
        val sharp=(lap/n / maxOf(18.0,contrast) / .55).coerceIn(0.0,1.0).toFloat()
        val detail=(minOf(w,h)/72f).coerceIn(0f,1f)
        val exposure=(1.0-kotlin.math.abs(mean-128.0)/128.0).coerceIn(0.0,1.0).toFloat()
        val contrastFactor=(contrast/22.0).coerceIn(0.0,1.0).toFloat()
        val quality=sharp*(.55f+.45f*detail)*(.6f+.4f*confidence.coerceIn(0f,1f))*
            (.65f+.35f*exposure)*(.65f+.35f*contrastFactor)*coverage
        // Keep up to four well-separated, usable crops for session-only comparison.
        if (minOf(w,h) >= 24 && confidence >= .55f && quality >= .15f && coverage >= .85f) {
            val near = t.faceCandidates.filter { abs(it.ms-time)<700L }
            val replace = if (near.isNotEmpty()) near.minByOrNull { it.quality }
                else if (t.faceCandidates.size >= 4) t.faceCandidates.minByOrNull { it.quality } else null
            if (replace == null || quality > replace.quality + .005f) {
                val chip = Bitmap.createBitmap(112,112,Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(chip)
                canvas.drawColor(android.graphics.Color.GRAY)
                val sorted = eyes.sortedBy { it.first }
                val matrix = android.graphics.Matrix()
                val aligned = sorted.size == 2 && sorted.all { it.first.isFinite() && it.second.isFinite() && b.contains(it.first,it.second) } &&
                    sorted[1].first-sorted[0].first >= 7f &&
                    matrix.setPolyToPoly(floatArrayOf(sorted[0].first,sorted[0].second,sorted[1].first,sorted[1].second),0,
                        floatArrayOf(38f,52f,74f,52f),0,2)
                val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                if (aligned) canvas.drawBitmap(bitmap,matrix,paint)
                else canvas.drawBitmap(core,null,RectF(0f,0f,112f,112f),paint)
                replace?.let { t.faceCandidates.remove(it); it.bitmap.recycle() }
                t.faceCandidates.add(FaceCandidate(time,quality,chip))
            }
        }
        // Keep a low-quality real face if nothing better exists. Replace it when
        // a later sharp frame is observed, even if that face is smaller.
        if (t.face != null && quality <= t.quality + .005f) return
        val px=kotlin.math.floor(b.left-b.width()*.16f).toInt().coerceIn(0,bitmap.width-1)
        val py=kotlin.math.floor(b.top-b.height()*.22f).toInt().coerceIn(0,bitmap.height-1)
        val pr=kotlin.math.ceil(b.right+b.width()*.16f).toInt().coerceIn(px+1,bitmap.width)
        val pb=kotlin.math.ceil(b.bottom+b.height()*.15f).toInt().coerceIn(py+1,bitmap.height)
        val padded=Bitmap.createBitmap(bitmap,px,py,pr-px,pb-py)
        val scale=minOf(1f,256f/maxOf(padded.width,padded.height))
        val candidate=Bitmap.createScaledBitmap(padded,(padded.width*scale).toInt().coerceAtLeast(1),
            (padded.height*scale).toInt().coerceAtLeast(1),true)
        t.face=candidate.copy(Bitmap.Config.ARGB_8888,false)
        t.quality=quality
    }

    fun save(dir: File, analysis: String = "Playback/live samples", endMs: Long = 0L): File {
        dir.mkdirs()
        val rows = JSONArray()
        for (t in tracks) {
            val name = "person_${t.id}.jpg"
            t.face?.let { File(dir,name).outputStream().use { out -> it.compress(Bitmap.CompressFormat.JPEG,95,out) } }
            val chips = JSONArray()
            t.faceCandidates.sortedByDescending { it.quality }.forEachIndexed { i, c ->
                val chipName = "compare_${t.id}_${i}.jpg"
                File(dir,chipName).outputStream().use { out -> c.bitmap.compress(Bitmap.CompressFormat.JPEG,95,out) }
                chips.put(JSONObject().put("file",chipName).put("ms",c.ms).put("quality",c.quality.toDouble()))
            }
            rows.put(JSONObject().put("id",t.id).put("first",t.first).put("last",t.last).put("frames",t.frames).put("faceSamples",t.faceSamples).put("forward",t.forward).put("phoneSamples",t.phoneSamples).put("photo",if(t.face!=null) name else "").put("quality",t.quality.toDouble()).put("faceCandidates",chips).put("clothes",JSONArray(t.appearance?.map{it.toDouble()} ?: emptyList<Double>())).put("samples",JSONArray().apply { t.samples.forEach { put(JSONArray().put(it.ms).put(if(it.phone) 1 else 0).put(it.orientation).put(JSONArray(it.box.map { v -> v.toDouble() }))) } }))
        }
        val suggestions = JSONArray()
        for (a in tracks) for (b in tracks) {
            val gap = b.first-a.last
            if (gap !in 1L..45000L || a.face == null || b.face == null) continue
            val sim = similarity(a.appearance,b.appearance)
            if (sim >= .82f) suggestions.put(JSONObject().put("a",a.id).put("b",b.id).put("gap",gap).put("similarity",sim.toDouble()))
        }
        return File(dir,"people.json").apply { writeText(JSONObject().put("analysis",analysis).put("endMs",endMs).put("frameCounts",frameCounts).put("people",rows).put("events",events).put("suggestions",suggestions).toString()) }
    }
}

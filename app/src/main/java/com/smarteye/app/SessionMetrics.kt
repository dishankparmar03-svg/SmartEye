package com.smarteye.app

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Report-only measurements. A missing detection is not proof of absence. */
class SessionMetrics(
    private val raw: List<JSONObject>,
    val people: List<JSONObject>,
    frames: JSONArray,
    requestedEnd: Long,
    val graceSeconds: Int = 5
) {
    data class Seen(var forward: Boolean = false, var away: Boolean = false, var phone: Boolean = false)
    data class Interval(val first: Long, val last: Long)
    data class Trend(val start: Long, val end: Long, val samples: Int, val average: Double?, val peak: Int?, val score: Double?, val faces: Int)
    private val rawById = raw.associateBy { it.getInt("id") }
    private fun samples(p: JSONObject): List<JSONArray> {
        val a = p.optJSONArray("samples") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONArray(it) }
    }
    fun observations(p: JSONObject): Map<Long, Seen> {
        val ids = p.optString("sourceIds", p.getInt("id").toString()).split(',').mapNotNull { it.trim().toIntOrNull() }
        val times = sortedMapOf<Long, Seen>()
        for (id in ids) for (s in rawById[id]?.let { samples(it) } ?: emptyList()) {
            val o = times.getOrPut(s.getLong(0)) { Seen() }
            o.phone = o.phone || s.optInt(1) == 1
            o.forward = o.forward || s.optInt(2, -1) == 1
            o.away = o.away || s.optInt(2, -1) == 0
        }
        return times
    }
    private val reviewed = people.associate { it.getInt("id") to observations(it) }
    // Frame metadata includes empty frames. Legacy data falls back to nonempty observations only.
    val completeFrameLog = frames.length() > 0
    private val occupancy = sortedMapOf<Long, Int>().apply {
        for (i in 0 until frames.length()) {
            val f = frames.optJSONArray(i) ?: continue
            put(f.getLong(0), f.getInt(1))
        }
        if (isEmpty()) for (p in raw) for (s in samples(p)) {
            val t = s.getLong(0); put(t, (get(t) ?: 0) + 1)
        }
    }
    val endMs = maxOf(requestedEnd, occupancy.lastKeyOrNull() ?: 0L, raw.maxOfOrNull { it.optLong("last") } ?: 0L)
    private fun <K,V> java.util.SortedMap<K,V>.lastKeyOrNull(): K? = if(isEmpty()) null else lastKey()
    val sampleCount get() = occupancy.size
    val averageOccupancy: Double? get() = occupancy.values.takeIf { it.isNotEmpty() }?.average()
    val peakOccupancy: Int? get() = occupancy.values.maxOrNull()
    val validFaces get() = people.sumOf { it.optInt("faceSamples") }
    val score: Double? get() = validFaces.takeIf { it > 0 }?.let { people.sumOf { p -> p.optInt("forward") }.toDouble() / it }
    fun score(p: JSONObject): Double? = p.optInt("faceSamples").takeIf { it > 0 }?.let { p.optInt("forward").toDouble() / it }
    fun phone(p: JSONObject): String = when {
        p.optInt("phoneSamples") > 0 -> "Repeated candidate"
        p.optInt("rawPhoneSamples") > 0 -> "Single / isolated"
        else -> "Not observed"
    }
    // A gap over 2 seconds or an intervening analysed frame without this track starts another observed interval.
    fun intervals(p: JSONObject): List<Interval> {
        val ts = (reviewed[p.getInt("id")] ?: observations(p)).keys.sorted()
        if (ts.isEmpty()) return emptyList()
        val result = mutableListOf<Interval>()
        var first = ts.first(); var last = first
        for (t in ts.drop(1)) {
            val gap = t - last
            val missed = completeFrameLog && occupancy.tailMap(last + 1).firstKeyOrNull()?.let { it < t } == true
            if (gap > 2000L || missed) { result.add(Interval(first,last)); first = t }
            last = t
        }
        result.add(Interval(first,last)); return result
    }
    private fun <K,V> java.util.SortedMap<K,V>.firstKeyOrNull(): K? = if(isEmpty()) null else firstKey()
    fun observedMs(p: JSONObject): Long? = intervals(p).takeIf { it.isNotEmpty() }?.sumOf { it.last-it.first }
    fun timing(p: JSONObject): String {
        if (endMs <= 0 || !completeFrameLog) return "Window unavailable"
        if ((reviewed[p.getInt("id")] ?: observations(p)).isEmpty()) return "Insufficient observations"
        val grace = graceSeconds * 1000L
        if (endMs <= 2*grace) return "Short session"
        if (occupancy.isEmpty() || occupancy.firstKey()>grace || endMs-occupancy.lastKey()>grace) return "Window incomplete"
        val late = p.optLong("first") > grace
        val early = endMs-p.optLong("last") > grace
        return when { late && early -> "First late / last early"; late -> "First observed late"; early -> "Last observed early"; else -> "Seen near both ends" }
    }
    fun trend(): List<Trend> {
        // Limit very long sessions to roughly 180 rows, never below 10 seconds per bin.
        val step = maxOf(10000L, ((endMs / 180 + 9999) / 10000) * 10000)
        val buckets = occupancy.entries.groupBy { it.key / step }
        val faces = mutableMapOf<Long, IntArray>()
        for (obs in reviewed.values) for ((t,o) in obs) if (o.forward != o.away) {
            val x = faces.getOrPut(t/step) { IntArray(2) }; x[0]++; if(o.forward)x[1]++
        }
        return (buckets.keys + faces.keys).distinct().sorted().map { b ->
            val counts = buckets[b].orEmpty().map { it.value }; val f = faces[b] ?: IntArray(2)
            Trend(b*step, minOf(endMs,(b+1)*step),counts.size,counts.takeIf{it.isNotEmpty()}?.average(),counts.maxOrNull(),f[0].takeIf{it>0}?.let{f[1].toDouble()/it},f[0])
        }
    }
    fun seconds(ms: Long): Double = ms / 1000.0
    fun time(ms: Long): String = String.format(Locale.US,"%02d:%02d:%02d",ms/3600000,(ms/60000)%60,(ms/1000)%60)
    fun percent(value: Double?): String = value?.let { String.format(Locale.US,"%.0f%%",it*100) } ?: "Unavailable"
    fun decimal(value: Double?): String = value?.let { String.format(Locale.US,"%.1f",it) } ?: "Unavailable"
}

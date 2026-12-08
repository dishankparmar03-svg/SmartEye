package com.smarteye.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Report-only editing. Original records remain untouched. Original tracks are preserved. */
class ReportCleanup(private val raw: List<JSONObject>, private val dir: File?) {
    data class Group(val ids: List<Int>, val name: String, val hidden: Boolean = false)
    var groups = raw.map { p -> Group(listOf(p.getInt("id")), "Person ${p.getInt("id")}", !hasPhoto(p) || p.optInt("frames") < 3) }
        private set
    val log = mutableListOf<String>()
    val diagnostics = mutableListOf<ContinuityMerge.Decision>()
    init { groups.filter { it.hidden }.forEach { log.add("Auto-hidden ${it.name}: missing face or fewer than 3 samples") } }
    private fun hasPhoto(p: JSONObject) = p.optString("photo").let { it.isNotBlank() && dir != null && File(dir,it).isFile }
    fun rename(id: Int, name: String) { groups = groups.map { if(it.ids.first()==id) it.copy(name=name) else it }; log.add("Renamed $id to $name") }
    fun hide(id: Int, hidden: Boolean) { groups = groups.map { if(it.ids.first()==id) it.copy(hidden=hidden) else it }; log.add("${if(hidden) "Hidden" else "Restored"} $id") }
    fun merge(ids: Set<Int>, automatic: Boolean = false, method: String = "face-similarity"): Boolean {
        val chosen = groups.filter { it.ids.first() in ids }
        if(chosen.size < 2) return false
        val all = chosen.flatMap { it.ids }.distinct().sorted()
        val members=raw.filter{it.getInt("id") in all}
        val merged = Group(all,chosen.first().name, automatic && (!members.any{hasPhoto(it)} || members.sumOf{it.optInt("frames")}<3))
        groups = (groups.filterNot { it in chosen } + merged).sortedBy { it.ids.first() }
        log.add("${if (automatic) "Automatic $method" else "Manual"} merge ${all.joinToString()} -> ${merged.name}")
        return true
    }
    fun split(id: Int) {
        val g = groups.firstOrNull { it.ids.first()==id && it.ids.size>1 } ?: return
        val originals = raw.filter { it.getInt("id") in g.ids }.map { p ->
            Group(listOf(p.getInt("id")),"Person ${p.getInt("id")}",!hasPhoto(p) || p.optInt("frames")<3)
        }
        groups = (groups.filterNot { it == g } + originals).sortedBy { it.ids.first() }
        log.add("Split ${g.name} back into ${g.ids.joinToString()}")
    }
    fun snapshot(): String = JSONObject().put("groups",JSONArray().apply { groups.forEach { put(JSONObject().put("ids",JSONArray(it.ids)).put("name",it.name).put("hidden",it.hidden)) } }).put("log",JSONArray(log)).put("diagnostics",JSONArray().apply { diagnostics.forEach { d -> put(JSONObject().put("a",d.a).put("b",d.b).put("score",d.score ?: JSONObject.NULL).put("reason",d.reason)) } }).toString()
    fun restore(value: String) {
        val obj = JSONObject(value); val a=obj.getJSONArray("groups")
        val restored=(0 until a.length()).map { i -> val g=a.getJSONObject(i); val ids=g.getJSONArray("ids"); Group((0 until ids.length()).map{ids.getInt(it)},g.getString("name"),g.getBoolean("hidden")) }
        if(restored.any { it.ids.isEmpty() } || restored.flatMap{it.ids}.sorted()!=raw.map{it.getInt("id")}.sorted()) return
        groups=restored; log.clear(); val l=obj.getJSONArray("log"); for(i in 0 until l.length()) log.add(l.getString(i))
        diagnostics.clear();val ds=obj.optJSONArray("diagnostics")
        for(i in 0 until (ds?.length()?:0)){val d=ds!!.getJSONObject(i);diagnostics.add(ContinuityMerge.Decision(d.getInt("a"),d.getInt("b"),if(d.isNull("score"))null else d.getDouble("score"),d.getString("reason")))}
    }
    fun record(g: Group): JSONObject {
        val ps=raw.filter { it.getInt("id") in g.ids }
        val best=ps.filter{hasPhoto(it)}.maxByOrNull{it.optDouble("quality",0.0)}
        // One entry per sampled source timestamp; conflicting orientation is unknown.
        data class Observation(var phone: Boolean=false, var forward: Boolean=false, var away: Boolean=false)
        val times=sortedMapOf<Long,Observation>()
        val complete=ps.all { it.has("samples") }
        if(complete) for(p in ps) { val a=p.getJSONArray("samples"); for(i in 0 until a.length()) { val s=a.getJSONArray(i); val o=times.getOrPut(s.getLong(0)){Observation()}; o.phone=o.phone||s.getInt(1)==1; o.forward=o.forward||s.getInt(2)==1; o.away=o.away||s.getInt(2)==0 } }
        val faces=if(complete) times.values.count{it.forward!=it.away} else ps.sumOf{it.optInt("faceSamples")}
        val forward=if(complete) times.values.count{it.forward&&!it.away} else ps.sumOf{it.optInt("forward")}
        val phoneTimes=times.filterValues{it.phone}.keys.toList()
        // Require at least two nearby positive samples; isolated positives remain in raw data.
        val confirmed=phoneTimes.indices.count{i -> (i>0 && phoneTimes[i]-phoneTimes[i-1]<=2000L)||(i+1<phoneTimes.size && phoneTimes[i+1]-phoneTimes[i]<=2000L)}
        val rawPhone=if(complete) phoneTimes.size else ps.sumOf{it.optInt("phoneSamples")}
        return JSONObject().put("id",g.ids.first()).put("name",g.name).put("sourceIds",g.ids.joinToString(", ")).put("hidden",g.hidden)
            .put("first",ps.minOf{it.getLong("first")}).put("last",ps.maxOf{it.getLong("last")})
            .put("frames",if(complete) times.size else ps.sumOf{it.optInt("frames")}).put("faceSamples",faces).put("forward",forward)
            .put("phoneSamples",if(complete) confirmed else rawPhone).put("rawPhoneSamples",rawPhone).put("photo",best?.optString("photo")?:"").put("quality",best?.optDouble("quality",0.0)?:0.0)
            .put("coverage",if(faces==0) "No orientation observations" else if((if(complete)times.size else ps.sumOf{it.optInt("frames")})>=10 && faces>=5) "More observations" else "Limited observations")
            .put("orientationCoverage",faces.toDouble()/maxOf(1,if(complete)times.size else ps.sumOf{it.optInt("frames")}))
    }
    fun visible()=groups.filterNot{it.hidden}.map{record(it)}
    fun owner(id: Int)=groups.firstOrNull{id in it.ids}
}

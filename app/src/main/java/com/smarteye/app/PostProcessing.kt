package com.smarteye.app

import org.json.JSONObject
import java.io.File
import android.content.Context

object PostProcessing {
    data class Result(val merged:Int,val usable:Int,val diagnostics:List<ContinuityMerge.Decision>)
    fun run(context:Context, raw:List<JSONObject>, dir:File, reviewed:ReportCleanup, progress:(String)->Unit):Result {
        val diagnostics=mutableListOf<ContinuityMerge.Decision>()
        progress("Pass 1: existing face cleanup")
        val face=try { FaceAutoMerge.analyze(context,raw,dir,progress) } catch(e:Exception) {
            if(e is InterruptedException || Thread.currentThread().isInterrupted) throw InterruptedException()
            reviewed.log.add("Face cleanup unavailable: ${e.message}; continuing with trajectory evidence.");null
        }
        var merged=0
        face?.diagnostics?.forEach { (a,b,reason)->diagnostics.add(ContinuityMerge.Decision(a,b,null,reason)) }
        face?.clusters?.forEach { c -> if(reviewed.merge(c.ids.toSet(),automatic=true)) {
            merged+=c.ids.size-1
            diagnostics.add(ContinuityMerge.Decision(c.ids.first(),c.ids.last(),null,"Accepted: existing face pass (${c.ids.joinToString()})"))
        } }
        progress("Pass 2: short-gap trajectory cleanup")
        val tracks=raw.map { p ->
            val samples=p.optJSONArray("samples")
            val points=(0 until (samples?.length()?:0)).mapNotNull { i ->
                val row=samples!!.getJSONArray(i);val b=row.optJSONArray(3) ?: return@mapNotNull null
                if(b.length()!=4) return@mapNotNull null
                val v=List(4){b.optDouble(it,Double.NaN)}
                if(v.any{!it.isFinite()} || v[2]<=0 || v[3]<=0) null else ContinuityMerge.Point(row.getLong(0),v[0],v[1],v[2],v[3])
            }.distinctBy{it.ms}.sortedBy{it.ms}
            val a=p.optJSONArray("clothes")
            val clothes=(0 until (a?.length()?:0)).map{a!!.optDouble(it,0.0)}
            if(points.isEmpty()) diagnostics.add(ContinuityMerge.Decision(p.getInt("id"),p.getInt("id"),null,"Trajectory pass: no saved box samples"))
            ContinuityMerge.Track(p.getInt("id"),points,clothes)
        }
        val result=ContinuityMerge.run(tracks,reviewed.groups.map{it.ids})
        diagnostics.addAll(result.decisions)
        for(group in result.groups) {
            val owners=group.mapNotNull{reviewed.owner(it)?.ids?.firstOrNull()}.toSet()
            if(owners.size>1 && reviewed.merge(owners,automatic=true, method="short-gap trajectory")) merged+=owners.size-1
        }
        reviewed.log.add("Automatic cleanup: $merged fragments consolidated in two passes. Face comparisons available for ${face?.usable?:0}/${raw.size} tracks. Track association is estimated.")
        reviewed.groups.forEach { g ->
            val p=reviewed.record(g)
            if(g.hidden) diagnostics.add(ContinuityMerge.Decision(g.ids.first(),g.ids.first(),null,"Unresolved: hidden group; raw data retained"))
            else if(p.optInt("faceSamples")<5) diagnostics.add(ContinuityMerge.Decision(g.ids.first(),g.ids.first(),null,"Limited orientation observations: ${p.optInt("faceSamples")}"))
        }
        reviewed.diagnostics.clear();reviewed.diagnostics.addAll(diagnostics)
        return Result(merged,face?.usable?:0,diagnostics)
    }
}

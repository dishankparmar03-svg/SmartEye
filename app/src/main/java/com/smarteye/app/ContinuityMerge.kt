package com.smarteye.app

import kotlin.math.*

/** Report-only association of short gaps in anonymous trajectories, not a facial identifier. */
object ContinuityMerge {
    data class Point(val ms: Long, val x: Double, val y: Double, val w: Double, val h: Double)
    data class Track(val id: Int, val points: List<Point>, val clothes: List<Double>)
    data class Decision(val a: Int, val b: Int, val score: Double?, val reason: String)
    data class Result(val groups: List<List<Int>>, val decisions: List<Decision>)
    private fun appearance(a: Track,b: Track): Double? {
        if(a.clothes.size!=128 || b.clothes.size!=128) return null
        return a.clothes.indices.sumOf { min(a.clothes[it],b.clothes[it]) }/2.0
    }
    private fun dist(a: Point,b: Point): Double = hypot((a.x-b.x)/max(.015,max(a.w,b.w)),(a.y-b.y)/max(.015,max(a.h,b.h)))
    private fun score(a: Track,b: Track): Pair<Double?,String> {
        val p=a.points.lastOrNull() ?: return null to "Missing trajectory"
        val q=b.points.firstOrNull() ?: return null to "Missing trajectory"
        val gap=q.ms-p.ms
        if(gap<=0) return null to "Overlapping observation ranges"
        if(gap>1800) return null to "Gap too long for motion-only merge"
        val app=appearance(a,b) ?: return null to "Missing clothing evidence"
        if(app<.72) return null to "Clothing differs"
        val size=min(p.w,q.w)/max(.001,max(p.w,q.w))*min(p.h,q.h)/max(.001,max(p.h,q.h))
        if(size<.40) return null to "Large box-size change"
        val direct=dist(p,q)
        // A bounded motion extrapolation is useful, but camera movement makes it unreliable by itself.
        val prev=a.points.dropLast(1).lastOrNull { p.ms-it.ms in 80L..1000L }
        val pred=if(prev!=null) {
            val f=(gap.toDouble()/(p.ms-prev.ms)).coerceIn(0.0,1.5)
            p.copy(x=p.x+((p.x-prev.x)*f).coerceIn(-p.w*.6,p.w*.6),y=p.y+((p.y-prev.y)*f).coerceIn(-p.h*.6,p.h*.6))
        } else p
        val d=min(direct,dist(pred,q)+.10)
        if(d>.55 || direct>1.0) return null to "Spatial discontinuity"
        val s=.44*app+.32*(1-d/.85).coerceIn(0.0,1.0)+.10*size+.14*(1-gap/1800.0)
        return if(s>=.72) s to "Eligible" else null to "Insufficient combined evidence"
    }
    fun run(input: List<Track>, initial: List<List<Int>>): Result {
        val tracks=input.associateBy{it.id}
        val groups=initial.map{it.toMutableList()}.toMutableList()
        val decisions=mutableListOf<Decision>()
        val candidates=mutableListOf<Decision>()
        for(a in input) for(b in input) if(a.id!=b.id && (a.points.lastOrNull()?.ms ?: Long.MAX_VALUE)<(b.points.firstOrNull()?.ms ?: Long.MIN_VALUE)) {
            if(Thread.currentThread().isInterrupted) throw InterruptedException()
            val (s,why)=score(a,b)
            // Only log near-time comparisons to keep reports manageable.
            if(b.points.first().ms-a.points.last().ms<=1800) decisions.add(Decision(a.id,b.id,s,why))
            if(s!=null) candidates.add(Decision(a.id,b.id,s,why))
        }
        fun owner(id:Int)=groups.firstOrNull{id in it}
        fun conflict(a:List<Int>,b:List<Int>):Boolean = a.any { x -> b.any { y ->
            val p=tracks[x]?.points.orEmpty();val q=tracks[y]?.points.orEmpty()
            p.isEmpty() || q.isEmpty() || (p.first().ms<=q.last().ms && q.first().ms<=p.last().ms)
        } }
        while(true) {
            val active=candidates.filter{ val a=owner(it.a);val b=owner(it.b);a!=null&&b!=null&&a!==b&&!conflict(a,b) }
            val best=active.sortedByDescending{it.score}.firstOrNull { e ->
                val a=owner(e.a);val b=owner(e.b)
                val rivals=active.filter { other -> other!=e && (owner(other.a)===a && owner(other.b)!==b || owner(other.b)===b && owner(other.a)!==a) }
                (e.score?:0.0)-(rivals.maxOfOrNull{it.score?:0.0}?:0.0)>=.075
            } ?: break
            val a=owner(best.a)!!;val b=owner(best.b)!!
            a.addAll(b);groups.remove(b)
            decisions.add(best.copy(reason="Accepted: short-gap continuity"))
        }
        candidates.forEach { e -> if(owner(e.a)!==owner(e.b)) decisions.add(e.copy(reason=if(conflict(owner(e.a)!!,owner(e.b)!!)) "Rejected: group overlap" else "Rejected: competing match")) }
        return Result(groups.map{it.sorted()},decisions)
    }
}

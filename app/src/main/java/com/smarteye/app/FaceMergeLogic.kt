package com.smarteye.app

/** Session-local candidate association; no names or persistent embeddings. */
object FaceMergeLogic {
    data class Track(val id: Int, val times: LongArray, val vectors: List<FloatArray>)
    data class Cluster(val ids: List<Int>, val minimumScore: Double)
    private fun dot(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size || a.isEmpty()) return -1.0
        return a.indices.sumOf { a[it].toDouble()*b[it] }.coerceIn(-1.0,1.0)
    }
    private fun overlap(a: LongArray,b: LongArray): Boolean {
        if (a.isEmpty() || b.isEmpty()) return true // unknown timing: cannot auto-merge
        var i=0; var j=0
        while(i<a.size && j<b.size) {
            val d=a[i]-b[j]
            if (kotlin.math.abs(d)<=80L) return true
            if (d<0) i++ else j++
        }
        return false
    }
    // A mixed-identity track is not a trustworthy input. Do not try to split it here.
    private fun coherent(v: List<FloatArray>): Boolean = v.isNotEmpty() &&
        v.indices.all { i -> (i+1 until v.size).all { j -> dot(v[i],v[j])>=.50 } }
    private fun pair(a: Track,b: Track): Double {
        if(overlap(a.times,b.times)) return -1.0
        val scores=a.vectors.flatMap { x -> b.vectors.map { y -> dot(x,y) } }.sorted()
        if(scores.isEmpty()) return -1.0
        val median=(scores[(scores.size-1)/2]+scores[scores.size/2])/2
        // More stringent for single-crop tracks; multi-crop matches need repeated agreement.
        if(a.vectors.size==1 || b.vectors.size==1) {
            if(median<.76 || scores.last()<.81) return -1.0
        } else if(median<.67 || scores.last()<.78 || scores.count { it>=.72 }<2 || scores.first()<.43) return -1.0
        return median
    }
    fun cluster(input: List<Track>, diagnostic: (Int,Int,String)->Unit = {_,_,_->}, progress: (Int,Int)->Unit = {_,_->}): List<Cluster> {
        val tracks=input.filter { coherent(it.vectors) && it.times.isNotEmpty() }.sortedBy { it.id }
        input.filter { it !in tracks }.forEach { diagnostic(it.id,it.id,"Face pass: inconsistent samples or missing timing") }
        val n=tracks.size
        if(n<2) return emptyList()
        val scores=Array(n){DoubleArray(n){-1.0}}
        for(i in 0 until n) {
            if(Thread.currentThread().isInterrupted) throw InterruptedException()
            for(j in i+1 until n) {
                val a=tracks[i];val b=tracks[j];val score=pair(a,b);scores[i][j]=score;scores[j][i]=score
                diagnostic(a.id,b.id,if(overlap(a.times,b.times)) "Face pass: simultaneous sample conflict" else if(score<0) "Face pass: comparison below existing acceptance rule" else "Face pass: eligible pair")
            }
            progress(i+1,n)
        }
        // Complete linkage: every member must match every other member and be non-overlapping.
        // This prevents a chain of individually plausible matches merging dissimilar tracks.
        val groups=MutableList(n){mutableListOf(it)}
        fun between(a: List<Int>,b: List<Int>): Double = a.minOf { x -> b.minOf { y -> scores[x][y] } }
        while(true) {
            if(Thread.currentThread().isInterrupted) throw InterruptedException()
            var best=-1.0; var bi=-1; var bj=-1
            for(i in groups.indices) for(j in i+1 until groups.size) {
                val v=between(groups[i],groups[j]); if(v>best){best=v;bi=i;bj=j}
            }
            if(best<0 || bi<0) break
            // A competing incompatible cluster with almost the same score makes this ambiguous.
            // Temporarily block this pair and search for other unambiguous merges.
            val left=groups[bi]; val right=groups[bj]
            val ambiguous=groups.indices.any { k -> k!=bi && k!=bj &&
                ((between(left,groups[k])>=best-.035 && between(right,groups[k])<0) ||
                 (between(right,groups[k])>=best-.035 && between(left,groups[k])<0)) }
            if(ambiguous){diagnostic(tracks[left.first()].id,tracks[right.first()].id,"Face pass: competing cluster");for(x in left) for(y in right){scores[x][y]=-1.0;scores[y][x]=-1.0};continue}
            left.addAll(right);groups.removeAt(bj)
        }
        return groups.filter { it.size>1 }.map { g ->
            Cluster(g.map{tracks[it].id}.sorted(),g.indices.minOf { i -> if(i==g.lastIndex) 1.0 else (i+1 until g.size).minOf { j -> scores[g[i]][g[j]] } })
        }
    }
}

package com.smarteye.app

import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Compact presentation export. The original PersonWorkbook remains the audit export. */
object PresentationWorkbook {
    private fun esc(s: String) = s.filter { it >= ' ' || it == '\n' || it == '\t' || it == '\r' }.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;")
    private data class Cell(val value: Any?, val format: Int = 0) // 0 text/general, 1 percent, 2 decimal, 3 elapsed time
    private fun c(value: Any?, format: Int = 0) = Cell(value,format)
    private data class Sheet(val name: String,val title: String,val subtitle: String,val headers: List<String>,val rows: List<List<Cell>>,val widths: List<Int>,val photo: Boolean = false,val bars: Int? = null)
    fun write(out: OutputStream, mode: String, report: String, analysis: String, metrics: SessionMetrics, dir: File?, hidden: Int) {
        val attendance = mode == "ATTENDANCE"
        val people = metrics.people
        val modeName = if(attendance) "Attendance register" else "Classroom monitor"
        val source = report.lines().firstOrNull{it.startsWith("Source:")}?.substringAfter(": ") ?: "Unknown source"
        val date = report.lines().firstOrNull{it.startsWith("Time:")}?.substringAfter(": ") ?: ""
        fun elapsed(ms: Long?) = c(ms?.div(86400000.0),3)
        fun stat(name: String, value: Cell, note: String) = listOf(c(name),value,c(note))
        val summary = mutableListOf(
            stat("Session date",c(date),source),
            stat("Analysed window",elapsed(metrics.endMs),"Elapsed session time, not time of day"),
            stat("Reviewed people",c(people.size),"Estimated count after duplicate cleanup"),
            stat("Unresolved / excluded groups",c(hidden),"Review in the app or detailed audit export"),
            stat("Analysed frames",c(metrics.sampleCount),if(metrics.completeFrameLog)"Includes frames with no detections" else "Legacy log: excludes empty frames")
        )
        if(attendance) {
            summary.add(stat("Timing grace",c(metrics.graceSeconds),"Seconds from session start/end; no scheduled roster"))
            summary.add(stat("First observed late",c(people.count{metrics.timing(it) in listOf("First observed late","First late / last early")}.takeIf{people.any{p->metrics.timing(p) in listOf("First observed late","Last observed early","First late / last early","Seen near both ends")}}),"Observation flag only; not verified late arrival"))
            summary.add(stat("Last observed early",c(people.count{metrics.timing(it) in listOf("Last observed early","First late / last early")}.takeIf{people.any{p->metrics.timing(p) in listOf("First observed late","Last observed early","First late / last early","Seen near both ends")}}),"Observation flag only; not verified departure"))
        } else {
            summary.add(stat("Attention estimate",c(metrics.score,1),"Facing-forward fraction of valid reviewed face samples"))
            summary.add(stat("Average occupancy",c(metrics.averageOccupancy,2),"Mean detected people per analysed frame"))
            summary.add(stat("Peak occupancy",c(metrics.peakOccupancy),"Maximum simultaneous person detections"))
            summary.add(stat("Repeated phone candidates",c(people.count{it.optInt("phoneSamples")>0}),"Proximity detections, not confirmed use"))
            summary.add(stat("Isolated phone candidates",c(people.count{it.optInt("phoneSamples")==0 && it.optInt("rawPhoneSamples")>0}),"Single or isolated positive samples"))
            summary.add(stat("Valid orientation samples",c(metrics.validFaces),"Missing observations excluded from score"))
        }
        summary.add(stat("Analysis",c(if(analysis.startsWith("Deep scan")) "Deep analysis" else "Live / playback"),"Full technical details available in audit export"))
        summary.add(stat("Interpretation",c("Estimates only"),if(attendance)"Visibility is not proof of attendance or absence." else "Head orientation is not proof of mental attention."))
        val registerHeaders = if(attendance) listOf("Name / ID","Photo","First seen","Last seen","Observed time","Intervals","Timing flag") else listOf("Name / ID","Photo","Attention estimate","Phone candidate","Valid face samples","Orientation coverage")
        val registerRows = people.map { p ->
            val name = p.optString("name","Person ${p.getInt("id")}")
            val photo = p.optString("photo").takeIf{it.isNotBlank() && dir!=null && File(dir,it).isFile}
            if(attendance) listOf(c(name),c(if(photo==null)"Unavailable" else ""),elapsed(p.optLong("first")),elapsed(p.optLong("last")),elapsed(metrics.observedMs(p)),c(metrics.intervals(p).size),c(metrics.timing(p)))
            else listOf(c(name),c(if(photo==null)"Unavailable" else ""),c(metrics.score(p),1),c(metrics.phone(p)),c(p.optInt("faceSamples")),c(p.optDouble("orientationCoverage",0.0),1))
        }
        val third = if(attendance) {
            val rows = people.flatMap { p -> metrics.intervals(p).mapIndexed { i, span -> listOf(c(p.optString("name")),c(i+1),elapsed(span.first),elapsed(span.last),elapsed(span.last-span.first)) } }
            Sheet("Presence intervals","Observed presence intervals","Gaps over 2 s or intervening missed detections are not counted as observed time.",listOf("Name / ID","Interval","First seen","Last seen","Observed time"),rows,listOf(28,14,20,20,22))
        } else {
            val rows = metrics.trend().map { t -> listOf(elapsed(t.start),elapsed(t.end),c(t.average,2),c(t.peak),c(t.score,1),c(t.faces),c(t.samples)) }
            Sheet("Classroom trend","Classroom trend","Time bins show sampled occupancy and valid head-orientation estimates, not continuous measurements.",listOf("From","To","Avg. occupancy","Peak occupancy","Attention estimate","Valid face samples","Analysed frames"),rows,listOf(16,16,20,19,23,21,19),bars=4)
        }
        val sheets = listOf(
            Sheet("Summary","SMART EYE  |  $modeName","Reviewed session report · $source",listOf("Metric","Result","Interpretation"),summary,listOf(36,34,72)),
            Sheet(if(attendance)"Attendance" else "Individuals",if(attendance)"Individual attendance register" else "Individual classroom report",if(attendance)"Observed intervals only. Timing flags compare to the analysed window, not a scheduled class." else "Attention estimate = facing-forward observations / valid face observations. Blank = unavailable.",registerHeaders,registerRows,if(attendance)listOf(25,16,17,17,18,12,30) else listOf(25,16,23,26,19,24),true,if(attendance)null else 2),
            third
        )
        val photos = people.mapIndexedNotNull { i,p -> p.optString("photo").takeIf { it.isNotBlank() && dir!=null }?.let{File(dir,it)}?.takeIf{it.isFile}?.let{i to it} }
        val ns="http://schemas.openxmlformats.org"; val ss="$ns/spreadsheetml/2006/main"; val office="$ns/officeDocument/2006/relationships"; val rel="$ns/package/2006/relationships"
        ZipOutputStream(out).use { z ->
            fun put(n:String,b:ByteArray){z.putNextEntry(ZipEntry(n));z.write(b);z.closeEntry()}
            fun entry(n:String,s:String)=put(n,s.toByteArray(Charsets.UTF_8))
            fun link(id:String,type:String,target:String)="""<Relationship Id="$id" Type="$office/$type" Target="$target"/>"""
            fun rels(body:String)="""<Relationships xmlns="$rel">$body</Relationships>"""
            val sheetTypes=sheets.indices.joinToString(""){"""<Override PartName="/xl/worksheets/sheet${it+1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""}
            val trendCharts = !attendance && third.rows.isNotEmpty()
            val chartTypes = if (!trendCharts) "" else """<Override PartName="/xl/drawings/drawing2.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/><Override PartName="/xl/charts/chart1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawingml.chart+xml"/><Override PartName="/xl/charts/chart2.xml" ContentType="application/vnd.openxmlformats-officedocument.drawingml.chart+xml"/>"""
            val drawingType=if(photos.isEmpty())"" else """<Override PartName="/xl/drawings/drawing1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>"""
            entry("[Content_Types].xml","""<Types xmlns="$ns/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="jpg" ContentType="image/jpeg"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>$sheetTypes$drawingType$chartTypes</Types>""")
            entry("_rels/.rels",rels(link("rId1","officeDocument","xl/workbook.xml")))
            entry("xl/workbook.xml","""<workbook xmlns="$ss" xmlns:r="$office"><bookViews><workbookView activeTab="0"/></bookViews><sheets>${sheets.mapIndexed{i,s->"""<sheet name="${esc(s.name)}" sheetId="${i+1}" r:id="rId${i+1}"/>"""}.joinToString("")}</sheets></workbook>""")
            entry("xl/_rels/workbook.xml.rels",rels(sheets.indices.joinToString(""){link("rId${it+1}","worksheet","worksheets/sheet${it+1}.xml")}+link("rId4","styles","styles.xml")))
            // Compact corporate palette: navy title, teal headers, alternating light rows.
            val xfs = (0..1).flatMap{stripe->(0..3).map{fmt-> val num=listOf(0,10,2,164)[fmt]; """<xf numFmtId="$num" fontId="0" fillId="${if(stripe==0)0 else 4}" borderId="0" xfId="0" applyAlignment="1" applyFill="1" applyNumberFormat="1"><alignment vertical="center" wrapText="1"/></xf>""" }}.joinToString("")
            entry("xl/styles.xml","""<styleSheet xmlns="$ss"><numFmts count="1"><numFmt numFmtId="164" formatCode="[h]:mm:ss"/></numFmts><fonts count="3"><font><sz val="11"/><color rgb="FF203347"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font><font><b/><sz val="20"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font></fonts><fills count="5"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF16324D"/><bgColor indexed="64"/></patternFill></fill><fill><patternFill patternType="solid"><fgColor rgb="FF176C72"/><bgColor indexed="64"/></patternFill></fill><fill><patternFill patternType="solid"><fgColor rgb="FFF0F5F8"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="11">$xfs<xf numFmtId="0" fontId="2" fillId="2" borderId="0" xfId="0" applyAlignment="1" applyFont="1" applyFill="1"><alignment vertical="center"/></xf><xf numFmtId="0" fontId="0" fillId="4" borderId="0" xfId="0" applyAlignment="1" applyFill="1"><alignment vertical="center" wrapText="1"/></xf><xf numFmtId="0" fontId="1" fillId="3" borderId="0" xfId="0" applyAlignment="1" applyFont="1" applyFill="1"><alignment vertical="center" wrapText="1"/></xf></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
            fun cell(ref:String,v:Any?,style:Int):String = when(v) { null -> """<c r="$ref" s="$style"/>"""; is Number -> """<c r="$ref" s="$style"><v>$v</v></c>"""; else -> """<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">${esc(v.toString())}</t></is></c>""" }
            for ((i,s) in sheets.withIndex()) {
                val index=i+1; val last='A'+s.headers.lastIndex; val bottom=4+s.rows.size
                val title=cell("A1",s.title,8)+(1..s.headers.lastIndex).joinToString(""){cell("${'A'+it}1",null,8)}
                val sub=cell("A2",s.subtitle,9)
                val header=s.headers.mapIndexed{j,h->cell("${'A'+j}4",h,10)}.joinToString("")
                val data=s.rows.mapIndexed{r,row-> val rn=r+5; val style=if(r%2==0)0 else 4; """<row r="$rn" ht="${if(s.photo)72 else if(i==0)38 else 24}" customHeight="1">${row.mapIndexed{j,v->cell("${'A'+j}$rn",v.value,style+v.format)}.joinToString("")}</row>"""}.joinToString("")
                val cols=s.widths.mapIndexed{j,w->"""<col min="${j+1}" max="${j+1}" width="$w" customWidth="1"/>"""}.joinToString("")
                val filter=if(i!=0 && s.rows.isNotEmpty())"""<autoFilter ref="A4:$last$bottom"/>""" else ""
                val bars=if(s.bars!=null && s.rows.isNotEmpty()) { val col='A'+s.bars; """<conditionalFormatting sqref="${col}5:$col$bottom"><cfRule type="dataBar" priority="1"><dataBar><cfvo type="num" val="0"/><cfvo type="num" val="1"/><color rgb="FF94D4CD"/></dataBar></cfRule></conditionalFormatting>""" } else ""
                val drawing=if((s.photo && photos.isNotEmpty()) || (i==2 && trendCharts))"""<drawing r:id="rId1"/>""" else ""
                entry("xl/worksheets/sheet$index.xml","""<worksheet xmlns="$ss" xmlns:r="$office"><sheetPr><pageSetUpPr fitToPage="1"/></sheetPr><sheetViews><sheetView showGridLines="0" workbookViewId="0"><pane ySplit="4" topLeftCell="A5" activePane="bottomLeft" state="frozen"/><selection pane="bottomLeft" activeCell="A5" sqref="A5"/></sheetView></sheetViews><sheetFormatPr defaultRowHeight="18"/><cols>$cols</cols><sheetData><row r="1" ht="34" customHeight="1">$title</row><row r="2" ht="34" customHeight="1">$sub</row><row r="4" ht="34" customHeight="1">$header</row>$data</sheetData>$filter<mergeCells count="2"><mergeCell ref="A1:${last}1"/><mergeCell ref="A2:${last}2"/></mergeCells>$bars<printOptions horizontalCentered="1"/><pageMargins left="0.25" right="0.25" top="0.45" bottom="0.45" header="0.2" footer="0.2"/><pageSetup paperSize="9" orientation="landscape" fitToWidth="1" fitToHeight="0"/>$drawing</worksheet>""")
            }
            if (trendCharts) {
                val chartNs = "$ns/drawingml/2006/chart"
                val drawingNs = "$ns/drawingml/2006/main"
                val end = third.rows.size + 4
                fun ref(col: String) = "'Classroom trend'!" + '$' + col + '$' + "5:" + '$' + col + '$' + end
                val labels = third.rows.map { row ->
                    fun time(v: Any?): String { val sec = kotlin.math.round(((v as? Number)?.toDouble() ?: 0.0)*86400).toLong(); return "%02d:%02d".format(java.util.Locale.US,sec/60,sec%60) }
                    time(row[0].value) + "–" + time(row[1].value)
                }
                // Use explicit cached category labels and numeric values; the underlying source cells remain editable.
                fun series(id: Int, name: String, col: Int, color: String, fmt: String): String {
                    val vals = third.rows.mapIndexedNotNull { k,row -> (row[col].value as? Number)?.let { """<c:pt idx="$k"><c:v>$it</c:v></c:pt>""" } }.joinToString("")
                    val cats = labels.mapIndexed { k,v -> """<c:pt idx="$k"><c:v>${esc(v)}</c:v></c:pt>""" }.joinToString("")
                    return """<c:ser><c:idx val="$id"/><c:order val="$id"/><c:tx><c:v>${esc(name)}</c:v></c:tx><c:spPr><a:ln w="28575"><a:solidFill><a:srgbClr val="$color"/></a:solidFill></a:ln></c:spPr><c:marker><c:symbol val="circle"/><c:size val="5"/></c:marker><c:cat><c:strLit><c:ptCount val="${labels.size}"/>$cats</c:strLit></c:cat><c:val><c:numRef><c:f>${ref(('A'+col).toString())}</c:f><c:numCache><c:formatCode>$fmt</c:formatCode><c:ptCount val="${labels.size}"/>$vals</c:numCache></c:numRef></c:val><c:smooth val="0"/></c:ser>"""
                }
                fun chart(title: String, lines: String, percent: Boolean, legend: Boolean): String {
                    val scale = if(percent) """<c:max val="1"/><c:min val="0"/>""" else """<c:min val="0"/>"""
                    val fmt = if(percent) "0%" else "0.0"
                    val key = if(legend) """<c:legend><c:legendPos val="b"/><c:overlay val="0"/></c:legend>""" else ""
                    return """<c:chartSpace xmlns:c="$chartNs" xmlns:a="$drawingNs"><c:chart><c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="en-US" sz="1400" b="1"/><a:t>${esc(title)}</a:t></a:r></a:p></c:rich></c:tx><c:overlay val="0"/></c:title><c:plotArea><c:layout/><c:lineChart><c:grouping val="standard"/>$lines<c:marker val="1"/><c:smooth val="0"/><c:axId val="100"/><c:axId val="200"/></c:lineChart><c:catAx><c:axId val="100"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:delete val="0"/><c:axPos val="b"/><c:tickLblPos val="nextTo"/><c:crossAx val="200"/><c:crosses val="autoZero"/><c:auto val="1"/><c:lblAlgn val="ctr"/><c:lblOffset val="100"/></c:catAx><c:valAx><c:axId val="200"/><c:scaling><c:orientation val="minMax"/>$scale</c:scaling><c:delete val="0"/><c:axPos val="l"/><c:majorGridlines/><c:numFmt formatCode="$fmt" sourceLinked="0"/><c:tickLblPos val="nextTo"/><c:crossAx val="100"/><c:crosses val="autoZero"/><c:crossBetween val="between"/></c:valAx></c:plotArea>$key<c:plotVisOnly val="1"/><c:dispBlanksAs val="gap"/></c:chart></c:chartSpace>"""
                }
                entry("xl/charts/chart1.xml",chart("Classroom attention estimate",series(0,"Attention estimate",4,"176C72","0%"),true,false))
                entry("xl/charts/chart2.xml",chart("Classroom occupancy",series(0,"Average occupancy",2,"176C72","0.0")+series(1,"Peak occupancy",3,"16324D","0"),false,true))
                entry("xl/worksheets/_rels/sheet3.xml.rels",rels(link("rId1","drawing","../drawings/drawing2.xml")))
                fun anchor(id: Int, row: Int): String = """<xdr:twoCellAnchor><xdr:from><xdr:col>8</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>$row</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:to><xdr:col>20</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>${row+18}</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to><xdr:graphicFrame macro=""><xdr:nvGraphicFramePr><xdr:cNvPr id="$id" name="Chart $id"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/></xdr:xfrm><a:graphic><a:graphicData uri="$chartNs"><c:chart xmlns:c="$chartNs" r:id="rId$id"/></a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor>"""
                entry("xl/drawings/drawing2.xml","""<xdr:wsDr xmlns:xdr="$ns/drawingml/2006/spreadsheetDrawing" xmlns:a="$drawingNs" xmlns:r="$office">${anchor(1,3)}${anchor(2,22)}</xdr:wsDr>""")
                entry("xl/drawings/_rels/drawing2.xml.rels",rels(link("rId1","chart","../charts/chart1.xml")+link("rId2","chart","../charts/chart2.xml")))
            }
            if(photos.isNotEmpty()) {
                entry("xl/worksheets/_rels/sheet2.xml.rels",rels(link("rId1","drawing","../drawings/drawing1.xml")))
                val anchors=photos.mapIndexed{i,(row,file)-> val id=i+1;put("xl/media/face$id.jpg",file.readBytes());
                    val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}; android.graphics.BitmapFactory.decodeFile(file.absolutePath,opts)
                    val w=opts.outWidth.coerceAtLeast(1);val h=opts.outHeight.coerceAtLeast(1);val scale=840000.0/maxOf(w,h);val cx=(w*scale).toLong();val cy=(h*scale).toLong()
                    """<xdr:oneCellAnchor><xdr:from><xdr:col>1</xdr:col><xdr:colOff>40000</xdr:colOff><xdr:row>${row+4}</xdr:row><xdr:rowOff>30000</xdr:rowOff></xdr:from><xdr:ext cx="$cx" cy="$cy"/><xdr:pic><xdr:nvPicPr><xdr:cNvPr id="$id" name="Face $id"/><xdr:cNvPicPr/></xdr:nvPicPr><xdr:blipFill><a:blip r:embed="rId$id"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill><xdr:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic><xdr:clientData/></xdr:oneCellAnchor>"""
                }.joinToString("")
                entry("xl/drawings/drawing1.xml","""<xdr:wsDr xmlns:xdr="$ns/drawingml/2006/spreadsheetDrawing" xmlns:a="$ns/drawingml/2006/main" xmlns:r="$office">$anchors</xdr:wsDr>""")
                entry("xl/drawings/_rels/drawing1.xml.rels",rels(photos.indices.joinToString(""){link("rId${it+1}","image","../media/face${it+1}.jpg")}))
            }
        }
    }
}

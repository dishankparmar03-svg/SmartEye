package com.smarteye.app

import android.content.Intent
import android.content.ClipData
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ReportActivity : AppCompatActivity() {
    private lateinit var report: String
    private var format = 0
    private var peopleFile: File? = null
    private var people = org.json.JSONArray()
    private var events = org.json.JSONArray()
    private var suggestions = org.json.JSONArray()
    private var analysisSource = "Playback/live samples"
    private var frameCounts = org.json.JSONArray()
    private var analysedEnd = 0L
    private var graceSeconds = 5
    private val mode: String get() = intent.getStringExtra("MODE") ?: "UNKNOWN"
    private val attendance: Boolean get() = mode == "ATTENDANCE"
    private val specialised: Boolean get() = attendance || mode == "CLASSROOM"
    private var cachedMetrics: SessionMetrics? = null
    private fun metrics(): SessionMetrics = cachedMetrics ?: SessionMetrics(rawRecords(), records(), frameCounts, analysedEnd, graceSeconds).also { cachedMetrics = it }
    private lateinit var cleanup: ReportCleanup
    private val selected = mutableSetOf<Int>()
    private var showHidden = false
    private var autoWorker: Thread? = null
    private var automaticStatus = ""
    private var processing = false
    private var undoAutomatic: String? = null
    private fun rawRecords() = (0 until people.length()).map { people.getJSONObject(it) }
    private fun persist() { runCatching { peopleFile?.parentFile?.let { File(it,"review.json").writeText(cleanup.snapshot()) } } }
    private fun refresh() { cachedMetrics = null; persist(); selected.clear(); showPeople() }
    private val extensions = arrayOf("txt", "xlsx", "docx", "pdf", "xlsx")
    private val mimes = arrayOf("text/plain", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/pdf", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    private val savePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) result.data?.data?.let { uri ->
            attempt { contentResolver.openOutputStream(uri)?.use { export(it) } ?: error("Cannot open destination"); toast("Report saved") }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_report)
        applySmartEyeInsets()
        report = intent.getStringExtra("REPORT") ?: "No data."
        peopleFile = intent.getStringExtra("PEOPLE_FILE")?.let { File(it) }
        try { peopleFile?.let { val data = org.json.JSONObject(it.readText()); analysisSource=data.optString("analysis","Playback/live samples"); frameCounts = data.optJSONArray("frameCounts") ?: org.json.JSONArray(); analysedEnd=data.optLong("endMs"); people = data.getJSONArray("people"); events = data.getJSONArray("events"); suggestions = data.optJSONArray("suggestions") ?: org.json.JSONArray() } } catch (_: Exception) {}
        cleanup = ReportCleanup(rawRecords(),peopleFile?.parentFile)
        val reviewFile = peopleFile?.parentFile?.let { File(it,"review.json") }
        runCatching { reviewFile?.takeIf{it.isFile}?.let{cleanup.restore(it.readText())} }
        runCatching { undoAutomatic = peopleFile?.parentFile?.let { File(it,"before_auto.json").takeIf{f->f.isFile}?.readText() } }
        format = savedInstanceState?.getInt("format") ?: 0
        graceSeconds = savedInstanceState?.getInt("graceSeconds") ?: 5
        findViewById<TextView>(R.id.tvReportTitle).text = "${intent.getStringExtra("MODE") ?: "UNKNOWN"} SESSION REPORT"
        findViewById<TextView>(R.id.tvReportContent).text = if(specialised) "" else "Original session summary (before review)\n" + report
        findViewById<Button>(R.id.btnSaveReport).setOnClickListener { choose(false) }
        findViewById<Button>(R.id.btnShareReport).setOnClickListener { choose(true) }
        findViewById<Button>(R.id.btnDone).setOnClickListener { finish() }
        if (reviewFile?.isFile != true && people.length()>0 && peopleFile?.parentFile != null) startAutoMerge() else showPeople()
    }
    private fun setExportEnabled(enabled: Boolean) {
        findViewById<Button>(R.id.btnSaveReport).isEnabled=enabled
        findViewById<Button>(R.id.btnShareReport).isEnabled=enabled
    }
    private fun startAutoMerge() {
        if(processing) return
        val dir=peopleFile?.parentFile ?: return
        val raw=rawRecords()
        // Only run on a fresh review: preserve manual decisions and names.
        if(cleanup.groups.any { it.ids.size>1 || it.name != "Person ${it.ids.first()}" } || cleanup.log.any { it.startsWith("Manual") || it.startsWith("Hidden ") || it.startsWith("Restored ") }) {
            toast("Reset review first to rerun automatic cleanup.");return
        }
        val before=cleanup.snapshot()
        processing=true;automaticStatus="Preparing automatic cleanup…";selected.clear();setExportEnabled(false);showPeople()
        autoWorker=Thread {
            try {
                val reviewed=ReportCleanup(raw,dir).apply{restore(before)}
                val result=PostProcessing.run(applicationContext,raw,dir,reviewed) { message ->
                    runOnUiThread { if(!isDestroyed && processing) {
                        automaticStatus=message
                        findViewById<android.widget.LinearLayout>(R.id.peoplePanel).getChildAt(0)?.let { (it as? TextView)?.text=message }
                    } }
                }
                val removed=result.merged
                val snapshot=reviewed.snapshot()
                runOnUiThread {
                    if(!isDestroyed && !isFinishing && processing) {
                        undoAutomatic=before
                        runCatching { File(dir,"before_auto.json").writeText(before) }
                        cleanup.restore(snapshot);processing=false
                        automaticStatus="Automatic cleanup complete: $removed duplicate track fragments merged. Review possible errors before exporting."
                        setExportEnabled(true);refresh()
                    }
                }
            } catch(e: Throwable) {
                android.util.Log.e("SmartEye","Automatic cleanup failed",e)
                runOnUiThread { if(!isDestroyed && !isFinishing && processing) {
                    processing=false;automaticStatus="Automatic cleanup failed: ${e.message ?: e.javaClass.simpleName}. Original tracks retained."
                    setExportEnabled(true);showPeople()
                } }
            }
        }.apply { name="SmartEye-auto-cleanup";start() }
    }
    override fun onDestroy() {
        processing=false;autoWorker?.interrupt();super.onDestroy()
    }
    override fun onSaveInstanceState(outState: Bundle) { outState.putInt("format", format); outState.putInt("graceSeconds",graceSeconds); super.onSaveInstanceState(outState) }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    private fun attempt(action: () -> Unit) { try { action() } catch (e: Exception) { toast("Export failed: ${e.message}") } }
    private fun choose(share: Boolean) {
        AlertDialog.Builder(this).setTitle("Choose report format").setItems(if(specialised) arrayOf("Text (.txt)", "Excel — Presentation (.xlsx)", "Word (.docx)", "PDF (.pdf)", "Excel — Detailed audit (.xlsx)") else arrayOf("Text (.txt)", "Excel (.xlsx)", "Word (.docx)", "PDF (.pdf)")) { _, i ->
            format = i
            val name = "SmartEye_${mode}_${if(i==4) "Audit" else "Report"}_${System.currentTimeMillis()}.${extensions[i]}"
            attempt {
                if (share) {
                    val dir = File(cacheDir, "reports").apply { mkdirs() }
                    val file = File(dir, name)
                    file.outputStream().use { export(it) }
                    val uri = FileProvider.getUriForFile(this, "$packageName.smarteye.reports", file)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = mimes[i]; putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri(name, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Share report"))
                } else savePicker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE); type = mimes[i]; putExtra(Intent.EXTRA_TITLE, name)
                })
            }
        }.setNegativeButton("Cancel", null).show()
    }
    private fun export(out: OutputStream) {
        when (format) { 0 -> out.write(fullReport().toByteArray(Charsets.UTF_8)); 1 -> excel(out); 2 -> office(out, false); 3 -> pdf(out); 4 -> excel(out, true) }
    }
    private fun records() = cleanup.visible()
    private fun score(p: org.json.JSONObject): Double? = p.getInt("faceSamples").takeIf { it > 0 }?.let { p.getInt("forward").toDouble()/it }
    private fun summary(p: org.json.JSONObject): String {
        val name=p.optString("name", "Person ${p.getInt("id")}")
        val m=metrics()
        return if(attendance) "$name | First: ${m.time(p.optLong("first"))} | Last: ${m.time(p.optLong("last"))} | Observed: ${m.observedMs(p)?.let{m.time(it)} ?: "Unavailable"} | ${m.timing(p)}"
        else if(mode=="CLASSROOM") "$name | Attention estimate: ${m.percent(score(p))} | Phone: ${m.phone(p)} | Valid face samples: ${p.optInt("faceSamples")}"
        else "$name | Facing camera: ${m.percent(score(p))} | Repeated phone candidate samples: ${p.optInt("phoneSamples")} / ${p.optInt("frames")} | ${p.optString("coverage")}"
    }
    private fun modeSummary(): String {
        val m=metrics()
        return if(attendance) "Reviewed people: ${m.people.size} · Observed window: ${m.time(m.endMs)}\nTiming grace: ${m.graceSeconds}s (session-relative, not a class schedule)\nPresence is estimated from sampled detections; unseen does not mean absent."
        else "Reviewed people: ${m.people.size} · Attention estimate: ${m.percent(m.score)}\nAverage occupancy: ${m.decimal(m.averageOccupancy)} · Peak: ${m.peakOccupancy ?: "Unavailable"}\nHead orientation is an estimate; phone proximity is not confirmed usage."
    }
    private fun fullReport() = if(specialised) "SMART EYE — ${if(attendance) "ATTENDANCE REGISTER" else "CLASSROOM REPORT"}\n" + report.lines().filter { it.startsWith("Mode:") || it.startsWith("Source:") || it.startsWith("Time:") }.joinToString("\n") +
        "\n" + modeSummary() + "\nUnresolved groups: ${cleanup.groups.count{it.hidden}}\n\n" + records().joinToString("\n") { summary(it) }
        else "SMART EYE — REVIEWED REPORT\n" + report.lines().filter { it.startsWith("Mode:") || it.startsWith("Source:") || it.startsWith("Time:") || it.startsWith("Analysis:") }.joinToString("\n") + "\nAnalysis data: $analysisSource\nReviewed people: ${records().size} | Raw tracks: ${people.length()}\n\n" + records().joinToString("\n"){summary(it)} + "\n\nORIGINAL SESSION SUMMARY (before review)\n" + report
    private fun auditReport() = if(!specialised) fullReport() else fullReport() + "\n\nReview log:\n" + cleanup.log.joinToString("\n") + "\n\nORIGINAL SESSION SUMMARY (before review)\n" + report
    private fun showPeople() {
        val panel = findViewById<android.widget.LinearLayout>(R.id.peoplePanel)
        panel.removeAllViews()
        fun label(s: String) = TextView(this).apply { text=s; setTextColor(android.graphics.Color.WHITE); setPadding(4,8,4,8) }
        fun button(s: String, action: () -> Unit) = Button(this).apply { text=s; setAllCaps(false); setOnClickListener { action() } }
        if(processing) {
            panel.addView(label(automaticStatus))
            panel.addView(android.widget.ProgressBar(this))
            return
        }
        if(automaticStatus.isNotBlank()) panel.addView(label(automaticStatus))
        panel.addView(label(if(specialised) modeSummary() else analysisSource))
        if(attendance) panel.addView(button("Change timing grace (${graceSeconds}s)") {
            val input=android.widget.EditText(this).apply { inputType=android.text.InputType.TYPE_CLASS_NUMBER; setText(graceSeconds.toString()) }
            AlertDialog.Builder(this).setTitle("Session-relative grace (seconds)").setMessage("Flags compare first/last observations to the start/end of this session, not to a scheduled class.").setView(input).setPositiveButton("Apply") { _,_->
                val n=input.text.toString().toIntOrNull(); if(n!=null && n in 0..3600) { graceSeconds=n; refresh() } else toast("Enter 0–3600 seconds")
            }.setNegativeButton("Cancel",null).show()
        })
        panel.addView(label("Unresolved groups: ${cleanup.groups.count{it.hidden}}" + if(attendance) "" else " · No orientation observations: ${records().count{it.optInt("faceSamples")==0}}"))
        panel.addView(button("Run automatic cleanup") { startAutoMerge() })
        if(undoAutomatic!=null) panel.addView(button("Undo automatic cleanup") {
            AlertDialog.Builder(this).setTitle("Undo automatic cleanup?").setMessage("This restores the report before automatic merging and discards later review edits.")
                .setPositiveButton("Undo") { _,_-> undoAutomatic?.let { cleanup.restore(it) };undoAutomatic=null;peopleFile?.parentFile?.let{File(it,"before_auto.json").delete()};automaticStatus="Automatic merges undone.";refresh() }.setNegativeButton("Cancel",null).show()
        })
        panel.addView(label("Reviewed: ${cleanup.visible().size} · Raw: ${people.length()} · Hidden groups: ${cleanup.groups.count{it.hidden}}\nSelect matching face cutouts and merge only if you confirm they are the same person."))
        panel.addView(button("Merge selected") {
            if(selected.size<2) toast("Select at least two people") else {
                val ids=selected.toSet()
                AlertDialog.Builder(this).setTitle("Confirm same person?").setMessage("Merge selected tracks and recalculate statistics? Only confirm if you have checked the footage or face cutouts.").setPositiveButton("Merge") { _,_->cleanup.merge(ids);refresh() }.setNegativeButton("Cancel",null).show()
            }
        })
        panel.addView(button(if(showHidden) "Hide excluded entries" else "Show excluded entries") { showHidden=!showHidden;selected.clear();showPeople() })
        panel.addView(button("Possible duplicate suggestions") {
            val items=(0 until suggestions.length()).mapNotNull { i -> val s=suggestions.getJSONObject(i);val a=cleanup.owner(s.getInt("a"));val b=cleanup.owner(s.getInt("b"));if(a==null||b==null||a==b||a.hidden||b.hidden) null else Triple(a,b,s) }
            if(items.isEmpty()) toast("No clothing/time suggestions available. You can still merge manually.") else AlertDialog.Builder(this).setTitle("Review candidates — not verified identities").setItems(items.map{(a,b,s)->"${a.name} + ${b.name} · gap ${s.getLong("gap")/1000}s"}.toTypedArray()){_,i->val (a,b,_)=items[i];selected.clear();selected.add(a.ids.first());selected.add(b.ids.first());showPeople();toast("Candidates selected. Compare photos before merging.")}.setNegativeButton("Close",null).show()
        })
        panel.addView(button("Reset review") { AlertDialog.Builder(this).setTitle("Reset edits?").setPositiveButton("Reset") { _,_->cleanup=ReportCleanup(rawRecords(),peopleFile?.parentFile);undoAutomatic=null;peopleFile?.parentFile?.let{File(it,"before_auto.json").delete()};automaticStatus="Review reset. Run automatic cleanup to merge again.";refresh() }.setNegativeButton("Cancel",null).show() })
        for (g in cleanup.groups.filter{showHidden||!it.hidden}) {
            val p=cleanup.record(g);val id=g.ids.first()
            val row=android.widget.LinearLayout(this).apply { orientation=android.widget.LinearLayout.HORIZONTAL;setPadding(0,8,0,4) }
            row.addView(android.widget.CheckBox(this).apply { isChecked=id in selected;setOnCheckedChangeListener{_,checked->if(checked)selected.add(id) else selected.remove(id)} })
            val photo=p.optString("photo")
            val size=(76*resources.displayMetrics.density).toInt()
            val image=android.widget.ImageView(this).apply { scaleType=android.widget.ImageView.ScaleType.FIT_CENTER;contentDescription="Face snapshot for ${g.name}";if(photo.isNotEmpty())setImageBitmap(android.graphics.BitmapFactory.decodeFile(File(peopleFile?.parentFile,photo).absolutePath)) }
            if(photo.isNotEmpty()) row.addView(image,android.widget.LinearLayout.LayoutParams(size,size))
            row.addView(label(summary(p)+"\nTracks: ${g.ids.joinToString()}"+(if(g.hidden)" · EXCLUDED" else if(photo.isEmpty())" · No face" else "")),android.widget.LinearLayout.LayoutParams(0,-2,1f))
            panel.addView(row)
            val actions=android.widget.LinearLayout(this).apply{orientation=android.widget.LinearLayout.HORIZONTAL}
            actions.addView(button("Rename") { val input=android.widget.EditText(this).apply{setText(g.name);setSingleLine(true)};AlertDialog.Builder(this).setTitle("Display name").setView(input).setPositiveButton("Save"){_,_->val name=input.text.toString().trim().take(80);if(name.isNotBlank()){cleanup.rename(id,name);refresh()}}.setNegativeButton("Cancel",null).show() },android.widget.LinearLayout.LayoutParams(0,-2,1f))
            actions.addView(button(if(g.hidden)"Restore" else "Exclude") { cleanup.hide(id,!g.hidden);refresh() },android.widget.LinearLayout.LayoutParams(0,-2,1f))
            panel.addView(actions)
            if(g.ids.size>1) panel.addView(button("Split merged tracks") {
                AlertDialog.Builder(this).setTitle("Restore original tracks?").setPositiveButton("Split") { _,_->cleanup.split(id);refresh() }.setNegativeButton("Cancel",null).show()
            })
        }
    }
    private fun excel(out: OutputStream, audit: Boolean = false) {
        if(specialised && !audit) { PresentationWorkbook.write(out, mode, report, analysisSource, metrics(), peopleFile?.parentFile, cleanup.groups.count{it.hidden}); return }
        val dir=peopleFile?.parentFile
        val playback=if(dir?.name=="deep") runCatching {
            val a=org.json.JSONObject(File(dir.parentFile,"playback/people.json").readText()).getJSONArray("people")
            (0 until a.length()).map{a.getJSONObject(it)}
        }.getOrDefault(emptyList()) else emptyList()
        PersonWorkbook.write(out, auditReport(), records(), events, dir, rawRecords(), cleanup, analysisSource, playback)
    }
    private fun xml(s: String): String = s.filter { it == '\t' || it == '\n' || it == '\r' || it >= ' ' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun office(out: OutputStream, excel: Boolean) {
        val ns = "http://schemas.openxmlformats.org"
        val rel = "$ns/package/2006/relationships"
        val office = "$ns/officeDocument/2006/relationships"
        val main = if (excel) "xl/workbook.xml" else "word/document.xml"
        val kind = if (excel) "spreadsheetml.sheet" else "wordprocessingml.document"
        ZipOutputStream(out).use { zip ->
            fun entry(name: String, content: String) { zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray(Charsets.UTF_8)); zip.closeEntry() }
            entry("[Content_Types].xml", """<Types xmlns="$ns/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/$main" ContentType="application/vnd.openxmlformats-officedocument.$kind.main+xml"/>${if (excel) """<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" else ""}</Types>""")
            entry("_rels/.rels", """<Relationships xmlns="$rel"><Relationship Id="rId1" Type="$office/officeDocument" Target="$main"/></Relationships>""")
            if (excel) {
                entry(main, """<workbook xmlns="$ns/spreadsheetml/2006/main" xmlns:r="$office"><sheets><sheet name="Session report" sheetId="1" r:id="rId1"/></sheets></workbook>""")
                entry("xl/_rels/workbook.xml.rels", """<Relationships xmlns="$rel"><Relationship Id="rId1" Type="$office/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
                val rows = report.lines().mapIndexed { i, line ->
                    val r = i + 1
                    val split = Regex("^\\[([^]]+)]\\s*(.*)$").matchEntire(line)
                    val values = if (split != null) listOf(split.groupValues[1], split.groupValues[2]) else listOf(line)
                    val cells = values.mapIndexed { j, value -> """<c r="${if (j == 0) "A" else "B"}$r" t="inlineStr"><is><t xml:space="preserve">${xml(value)}</t></is></c>""" }.joinToString("")
                    """<row r="$r">$cells</row>"""
                }.joinToString("")
                entry("xl/worksheets/sheet1.xml", """<worksheet xmlns="$ns/spreadsheetml/2006/main"><cols><col min="1" max="1" width="55" customWidth="1"/><col min="2" max="2" width="65" customWidth="1"/></cols><sheetData>$rows</sheetData></worksheet>""")
            } else {
                val paragraphs = fullReport().lines().joinToString("") { """<w:p><w:r><w:t xml:space="preserve">${xml(it)}</w:t></w:r></w:p>""" }
                entry(main, """<w:document xmlns:w="$ns/wordprocessingml/2006/main"><w:body>$paragraphs<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1000" w:right="1000" w:bottom="1000" w:left="1000"/></w:sectPr></w:body></w:document>""")
            }
        }
    }
    private fun pdf(out: OutputStream) {
        val doc = PdfDocument()
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f }
            var pageNo = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNo).create())
            var y = 48f
            fun line(s: String) {
                if (y > 790) { doc.finishPage(page); page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, ++pageNo).create()); y = 48f }
                page.canvas.drawText(s, 42f, y, paint); y += 17f
            }
            for (raw in fullReport().lines()) {
                var remaining = raw
                while (paint.measureText(remaining) > 510f) {
                    val n = paint.breakText(remaining, true, 510f, null).coerceAtLeast(1)
                    line(remaining.substring(0, n)); remaining = remaining.substring(n)
                }
                line(remaining)
            }
            for (person in records()) {
                val photo = person.optString("photo")
                if (photo.isEmpty()) continue
                val bmp = android.graphics.BitmapFactory.decodeFile(File(peopleFile?.parentFile, photo).absolutePath) ?: continue
                if (y > 670) { doc.finishPage(page); page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, ++pageNo).create()); y = 48f }
                line("${person.optString("name", "Person ${person.getInt("id")}")} — face snapshot")
                val scale = minOf(90f/bmp.width, 90f/bmp.height)
                page.canvas.drawBitmap(bmp, null, android.graphics.RectF(42f,y,42f+bmp.width*scale,y+bmp.height*scale), paint)
                y += 105f
                bmp.recycle()
            }
            doc.finishPage(page); doc.writeTo(out)
        } finally { doc.close() }
    }
}

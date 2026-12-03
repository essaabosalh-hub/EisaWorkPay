package com.eisa.workpay.data

import android.content.ContentResolver
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.room.withTransaction
import com.eisa.workpay.domain.PayrollCalculator
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.time.LocalDate
import java.util.Locale

/** Local-only import/export helpers. Backup restore replaces app records atomically. */
object TransferManager {
    suspend fun writeBackup(resolver: ContentResolver, uri: Uri, db: WorkDatabase) {
        val shifts = db.dao().allShifts(); val wages = db.dao().allWages(); val settings = db.dao().getSettings()
        val root = JSONObject().put("format", "eisa-workpay-backup-v1")
        root.put("shifts", JSONArray().apply { shifts.forEach { put(JSONObject().put("id", it.id).put("date", it.workDate).put("hours", it.hours).put("note", it.note)) } })
        root.put("wages", JSONArray().apply { wages.forEach { put(JSONObject().put("id", it.id).put("effectiveFrom", it.effectiveFrom).put("rate", it.hourlyRate).put("currency", it.currency).put("overtimeEnabled", it.overtimeEnabled).put("overtimeMultiplier", it.overtimeMultiplier)) } })
        root.put("settings", JSONObject().put("goal", settings?.monthlyHourGoal ?: 180.0).put("darkMode", settings?.darkMode ?: false))
        resolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(root.toString(2)) }
            ?: error("تعذر فتح ملف النسخة الاحتياطية")
    }

    suspend fun restoreBackup(resolver: ContentResolver, uri: Uri, db: WorkDatabase) {
        val raw = resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: error("تعذر قراءة ملف النسخة الاحتياطية")
        val root = JSONObject(raw)
        require(root.optString("format") == "eisa-workpay-backup-v1") { "صيغة النسخة الاحتياطية غير معروفة" }
        val shiftsJson = root.getJSONArray("shifts"); val wagesJson = root.getJSONArray("wages")
        val shifts = (0 until shiftsJson.length()).map { i -> shiftsJson.getJSONObject(i).let { ShiftEntity(workDate = it.getString("date"), hours = it.getDouble("hours"), note = it.optString("note")) } }
        val wages = (0 until wagesJson.length()).map { i -> wagesJson.getJSONObject(i).let { WageRateEntity(effectiveFrom = it.getString("effectiveFrom"), hourlyRate = it.getDouble("rate"), currency = it.getString("currency"), overtimeEnabled = it.optBoolean("overtimeEnabled"), overtimeMultiplier = it.optDouble("overtimeMultiplier", 1.5)) } }
        shifts.forEach { require(it.hours.isFinite() && it.hours > 0 && it.hours <= 24); LocalDate.parse(it.workDate) }
        wages.forEach {
            require(it.hourlyRate.isFinite() && it.hourlyRate >= 0 && it.overtimeMultiplier.isFinite() && it.overtimeMultiplier >= 1.0) { "قيمة الأجر أو معامل الإضافي غير صالح" }
            require(it.currency.isNotBlank()) { "رمز العملة لا يمكن أن يكون فارغاً" }
            LocalDate.parse(it.effectiveFrom.take(10))
        }
        val settingJson = root.optJSONObject("settings") ?: JSONObject()
        val restoredGoal = settingJson.optDouble("goal", 180.0).takeIf { it.isFinite() && it > 0 } ?: 180.0
        db.withTransaction {
            db.dao().clearShifts(); db.dao().clearWages()
            if (shifts.isNotEmpty()) db.dao().insertShifts(shifts)
            if (wages.isNotEmpty()) db.dao().insertWages(wages)
            db.dao().putSettings(SettingsEntity(monthlyHourGoal = restoredGoal, darkMode = settingJson.optBoolean("darkMode", false)))
        }
    }

    suspend fun writeCsv(resolver: ContentResolver, uri: Uri, db: WorkDatabase) {
        val shifts = db.dao().allShifts(); val wages = db.dao().allWages()
        val out = resolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8) ?: error("تعذر إنشاء التقرير")
        out.use {
            it.write("\uFEFFالتاريخ,عدد الساعات,الملاحظات,أجرة الساعة,العملة,المستحق\n")
            shifts.groupBy { s -> s.workDate }.toSortedMap().forEach { (date, items) ->
                val d = LocalDate.parse(date); val rate = PayrollCalculator.rateFor(d, wages)
                val hours = items.sumOf { s -> s.hours }; val pay = PayrollCalculator.payByCurrency(items, wages)
                fun csv(value: String) = "\"${value.replace("\"", "\"\"")}\""
                val note = items.map { s -> s.note }.filter { n -> n.isNotBlank() }.joinToString(" | ")
                val payText = pay.entries.joinToString(" + ") { (currency, amount) -> "$amount $currency" }
                it.write(listOf(date, hours.toString(), csv(note), (rate?.hourlyRate ?: 0.0).toString(), csv(rate?.currency.orEmpty()), csv(payText)).joinToString(",") + "\n")
            }
        }
    }

    suspend fun writePdf(resolver: ContentResolver, uri: Uri, db: WorkDatabase) {
        val shifts = db.dao().allShifts()
        val wages = db.dao().allWages()
        val rows = mutableListOf("عيسى – تقرير الدوام والرواتب", "تاريخ إنشاء التقرير: ${LocalDate.now()}", "")
        shifts.groupBy { it.workDate }.toSortedMap().forEach { (date, items) ->
            val workDate = LocalDate.parse(date)
            val hours = items.sumOf { it.hours }
            val earned = PayrollCalculator.payByCurrency(items, wages)
            val earnedText = earned.entries.joinToString(" + ") { (currency, amount) -> "${fmt(amount)} $currency" }.ifBlank { "0.00" }
            rows += "$date    مجموع الساعات: ${fmt(hours)}    المستحق: $earnedText"
            items.filter { it.note.isNotBlank() }.forEach { rows += "ملاحظة: ${it.note}" }
        }
        if (shifts.isEmpty()) rows += "لا توجد مناوبات مسجلة حتى الآن."

        // StaticLayout performs Arabic shaping and RTL paragraph layout, unlike Canvas.drawText.
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f; color = android.graphics.Color.BLACK }
        val reportText = rows.joinToString("\n")
        val layout = StaticLayout.Builder.obtain(reportText, 0, reportText.length, textPaint, 520)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(TextDirectionHeuristics.RTL)
            .setIncludePad(false)
            .setLineSpacing(4f, 1f)
            .build()
        val pdf = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val contentHeight = 740
        val pageCount = ((layout.height + contentHeight - 1) / contentHeight).coerceAtLeast(1)
        try {
            for (pageNo in 0 until pageCount) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNo + 1).create())
                page.canvas.save()
                page.canvas.clipRect(35f, 45f, 560f, 800f)
                page.canvas.translate(35f, 50f - pageNo * contentHeight)
                layout.draw(page.canvas)
                page.canvas.restore()
                pdf.finishPage(page)
            }
            resolver.openOutputStream(uri)?.use { pdf.writeTo(it) } ?: error("تعذر حفظ PDF")
        } finally {
            pdf.close()
        }
    }
    private fun fmt(value: Double) = String.format(Locale.US, "%.2f", value)
}

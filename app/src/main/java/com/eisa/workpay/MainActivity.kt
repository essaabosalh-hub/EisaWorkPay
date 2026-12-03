package com.eisa.workpay

import android.app.DatePickerDialog
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import com.eisa.workpay.data.*
import com.eisa.workpay.domain.PayrollCalculator
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Green = Color(0xFF145A45)
private val Pale = Color(0xFFE7F3ED)
private val fmt = DateTimeFormatter.ISO_LOCAL_DATE

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = WorkDatabase.get(this)
        setContent { EisaApp(db) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EisaApp(db: WorkDatabase) {
    val dao = db.dao(); val scope = rememberCoroutineScope(); val context = LocalContext.current
    val shifts by dao.shifts().collectAsStateWithLifecycle(emptyList())
    val wages by dao.wages().collectAsStateWithLifecycle(emptyList())
    val settings by dao.settings().collectAsStateWithLifecycle(null)
    var tab by remember { mutableIntStateOf(0) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var cycle by remember { mutableStateOf(PayrollCalculator.cycleStart(LocalDate.now())) }
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ShiftEntity?>(null) }
    var showWage by remember { mutableStateOf(false) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch { runCatching { TransferManager.writeBackup(context.contentResolver, uri, db) }.onSuccess { Toast.makeText(context, "تم إنشاء النسخة الاحتياطية", Toast.LENGTH_LONG).show() }.onFailure { Toast.makeText(context, "فشل النسخ: ${it.message}", Toast.LENGTH_LONG).show() } }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { TransferManager.restoreBackup(context.contentResolver, uri, db) }.onSuccess { Toast.makeText(context, "تمت استعادة البيانات", Toast.LENGTH_LONG).show() }.onFailure { Toast.makeText(context, "تعذرت الاستعادة: ${it.message}", Toast.LENGTH_LONG).show() } }
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch { runCatching { TransferManager.writeCsv(context.contentResolver, uri, db) }.onSuccess { Toast.makeText(context, "تم تصدير ملف Excel المتوافق", Toast.LENGTH_LONG).show() }.onFailure { Toast.makeText(context, "فشل التصدير: ${it.message}", Toast.LENGTH_LONG).show() } }
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch { runCatching { TransferManager.writePdf(context.contentResolver, uri, db) }.onSuccess { Toast.makeText(context, "تم تصدير PDF", Toast.LENGTH_LONG).show() }.onFailure { Toast.makeText(context, "فشل التصدير: ${it.message}", Toast.LENGTH_LONG).show() } }
    }

    // Do not write defaults based on collectAsState's initial null value: that can
    // overwrite an existing settings row before Room emits its first query result.
    LaunchedEffect(db) {
        if (dao.getSettings() == null) dao.putSettings(SettingsEntity())
    }
    val currentCycleShifts = PayrollCalculator.shiftsInCycle(shifts, cycle)
    val cycleHours = currentCycleShifts.sumOf { it.hours }
    val currency = wages.firstOrNull()?.currency ?: "ل.س"
    fun rateFor(date: String): WageRateEntity? = PayrollCalculator.rateFor(LocalDate.parse(date), wages)
    val currentCyclePay = PayrollCalculator.payByCurrency(currentCycleShifts, wages)

    MaterialTheme(colorScheme = if (settings?.darkMode == true) darkColorScheme(primary = Color(0xFF6BA98B)) else lightColorScheme(primary = Green, secondary = Color(0xFF6BA98B), background = Color(0xFFF7FAF8))) {
        Scaffold(topBar = { TopAppBar(title = { Column { Text("عيسى", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge); Text("إدارة الدوام والرواتب", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }, actions = { Icon(Icons.Default.LocalHospital, contentDescription = "هوية طبية", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 16.dp)) }) },
            bottomBar = { NavigationBar {
                listOf("الرئيسية", "التقويم", "الرواتب", "الإحصائيات", "الإعدادات").forEachIndexed { i, label ->
                    val icons = listOf(Icons.Default.Home, Icons.Default.CalendarMonth, Icons.Default.Payments, Icons.Default.BarChart, Icons.Default.Settings)
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icons[i], null) }, label = { Text(label) })
                }
            } }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(14.dp)) {
                when (tab) {
                    0 -> HomeScreen(cycle, cycleHours, currentCycleShifts.map { it.workDate }.distinct().size, formatPay(currentCyclePay), rateFor(LocalDate.now().format(fmt))?.hourlyRate ?: 0.0, currency, settings?.monthlyHourGoal ?: 180.0, onAdd = { selectedDate = LocalDate.now(); showAdd = true }, onCyclePrev = { cycle = cycle.minusMonths(1) }, onCycleNext = { cycle = cycle.plusMonths(1) })
                    1 -> CalendarScreen(shifts, selectedDate, onDate = { selectedDate = it; showAdd = true }, onPrev = { selectedDate = selectedDate.minusMonths(1) }, onNext = { selectedDate = selectedDate.plusMonths(1) })
                    2 -> PayrollScreen(cycle, currentCycleShifts, currentCyclePay, currency, onPrev = { cycle = cycle.minusMonths(1) }, onNext = { cycle = cycle.plusMonths(1) }, onEditDay = { selectedDate = it; showAdd = true })
                    3 -> StatsScreen(shifts, wages, currency)
                    else -> SettingsScreen(settings ?: SettingsEntity(), wages, onSaveSettings = { scope.launch { dao.putSettings(it) } }, onWage = { showWage = true }, onBackup = { backupLauncher.launch("eisa-backup.json") }, onRestore = { restoreLauncher.launch(arrayOf("application/json", "text/json", "*/*")) }, onPdf = { pdfLauncher.launch("eisa-report.pdf") }, onCsv = { csvLauncher.launch("eisa-report.csv") })
                }
            }
        }
    }
    if (showAdd) ShiftDialog(selectedDate, editing, shifts.filter { it.workDate == selectedDate.format(fmt) }, onEdit = { editing = it }, onDismiss = { showAdd = false; editing = null }, onSave = { date, hours, note, id ->
        scope.launch { if (id == null) dao.addShift(ShiftEntity(workDate = date.format(fmt), hours = hours, note = note)) else dao.updateShift(ShiftEntity(id, date.format(fmt), hours, note)) }
        showAdd = false; editing = null
    }, onDelete = { id -> scope.launch { dao.deleteShift(id) }; showAdd = false; editing = null })
    if (showWage) WageDialog(wages.firstOrNull()?.currency ?: "ل.س", onDismiss = { showWage = false }, onSave = { rate, curr, ot, mult ->
        scope.launch { dao.putWage(WageRateEntity(effectiveFrom = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")), hourlyRate = rate, currency = curr, overtimeEnabled = ot, overtimeMultiplier = mult)) }; showWage = false
    })
}

@Composable private fun CardBox(content: @Composable ColumnScope.() -> Unit) { Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), elevation = CardDefaults.cardElevation(2.dp)) { Column(Modifier.padding(16.dp), content = content) } }
@Composable private fun Metric(label: String, value: String) { Column(Modifier.padding(vertical = 5.dp)) { Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) } }

private fun formatPay(values: Map<String, Double>): String = if (values.isEmpty()) "0.00" else values.entries.joinToString(" + ") { "${fmtHours(it.value)} ${it.key}" }

@Composable fun HomeScreen(cycle: LocalDate, hours: Double, days: Int, pay: String, rate: Double, currency: String, goal: Double, onAdd: () -> Unit, onCyclePrev: () -> Unit, onCycleNext: () -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        item { Text("أهلاً بك في دفتر دوامك", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE، dd MMMM yyyy", Locale("ar"))), color = Color.Gray) }
        item { CardBox { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text("دورة راتب ${cycle.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ar"))} ${cycle.year}", fontWeight = FontWeight.Bold); Row { IconButton(onClick = onCyclePrev) { Icon(Icons.Default.ChevronLeft, null) }; IconButton(onClick = onCycleNext) { Icon(Icons.Default.ChevronRight, null) } } }; Text("${cycle.format(fmt)} – ${PayrollCalculator.cycleEndExclusive(cycle).minusDays(1).format(fmt)}", color = Color.Gray) } }
        item { CardBox { Metric("إجمالي الساعات", "%.2f ساعة".format(hours)); Metric("أيام الدوام المسجلة", days.toString()); Metric("أجرة الساعة الحالية", "${"%.2f".format(rate)} $currency"); Metric("المستحق حتى الآن", pay); Metric("متوسط ساعات يوم الدوام", if (days > 0) "%.2f ساعة".format(hours / days) else "0 ساعة") } }
        item { CardBox { Text("هدف ساعات الدورة", fontWeight = FontWeight.Bold); LinearProgressIndicator(progress = { (hours / goal.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)); Text("%.1f%% من هدف %.0f ساعة".format(hours / goal.coerceAtLeast(1.0) * 100, goal)) } }
        item { Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("تسجيل مناوبة جديدة") } }
    }
}

@Composable fun CalendarScreen(shifts: List<ShiftEntity>, selected: LocalDate, onDate: (LocalDate) -> Unit, onPrev: () -> Unit, onNext: () -> Unit) {
    val first = selected.withDayOfMonth(1); val offset = (first.dayOfWeek.value % 7 + 1) % 7 // Saturday first
    val days = first.lengthOfMonth()
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = onPrev) { Icon(Icons.Default.ChevronLeft, null) }; Text(first.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale("ar"))), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); IconButton(onClick = onNext) { Icon(Icons.Default.ChevronRight, null) } }
        Row(Modifier.fillMaxWidth()) { listOf("س", "ح", "ن", "ث", "ر", "خ", "ج").forEach { Text(it, Modifier.weight(1f), fontWeight = FontWeight.Bold) } }
        val cells = List(offset) { 0 } + (1..days).toList(); cells.chunked(7).forEach { week -> Row(Modifier.fillMaxWidth()) { week.forEach { day ->
            Box(Modifier.weight(1f).padding(2.dp).height(66.dp).background(if (day > 0 && shifts.any { it.workDate == first.withDayOfMonth(day).format(fmt) }) Pale else Color(0xFFF0F1F1), RoundedCornerShape(9.dp)).clickable(enabled = day > 0) { onDate(first.withDayOfMonth(day)) }.padding(4.dp)) {
                if (day > 0) { val h = shifts.filter { it.workDate == first.withDayOfMonth(day).format(fmt) }.sumOf { it.hours }; Column { Text(day.toString(), fontWeight = FontWeight.Bold); if (h > 0) Text("${h}س", color = Green, style = MaterialTheme.typography.labelSmall) } }
            }
        }; repeat(7-week.size) { Spacer(Modifier.weight(1f)) } } }
        Spacer(Modifier.height(10.dp)); Text("اضغط على اليوم لتسجيل مناوبة أو مراجعة تسجيلاته.", color = Color.Gray)
        val monthHours = shifts.filter { val d = LocalDate.parse(it.workDate); d.year == first.year && d.monthValue == first.monthValue }.sumOf { it.hours }
        CardBox { Metric("مجموع ساعات الشهر", "%.2f ساعة".format(monthHours)) }
    }
}

@Composable fun PayrollScreen(cycle: LocalDate, shifts: List<ShiftEntity>, pay: Map<String, Double>, currency: String, onPrev: () -> Unit, onNext: () -> Unit, onEditDay: (LocalDate) -> Unit) {
    val end = PayrollCalculator.cycleEndExclusive(cycle)
    val allDays = generateSequence(cycle) { d -> d.plusDays(1).takeIf { it.isBefore(end) } }.toList()
    val daily = shifts.groupBy { it.workDate }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrev) { Icon(Icons.Default.ChevronLeft, null) }
                Text("راتب ${cycle.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ar"))} ${cycle.year}", fontWeight = FontWeight.Bold)
                IconButton(onClick = onNext) { Icon(Icons.Default.ChevronRight, null) }
            }
            CardBox {
                Metric("مجموع ساعات الدورة", "%.2f ساعة".format(shifts.sumOf { it.hours }))
                Metric("إجمالي المستحق", formatPay(pay))
                Text("الفترة: ${cycle.format(fmt)} إلى ${end.minusDays(1).format(fmt)}")
                Text("كل يوم ضمن الدورة معروض مرة واحدة فقط.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
            Text("تفاصيل أيام الدورة", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
        }
        allDays.chunked(7).forEachIndexed { weekIndex, week ->
            items(week) { date ->
                val dateKey = date.format(fmt); val entries = daily[dateKey].orEmpty(); val hours = entries.sumOf { it.hours }
                Card(colors = CardDefaults.cardColors(containerColor = if (hours > 0) Pale else MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth().clickable { onEditDay(date) }) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(date.format(DateTimeFormatter.ofPattern("EEEE، dd/MM/yyyy", Locale("ar"))), fontWeight = FontWeight.SemiBold)
                            Text(if (hours > 0) "${entries.size} مناوبة مسجلة" else "لا يوجد دوام مسجل", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(if (hours > 0) "${fmtHours(hours)} ساعة" else "—", color = Green, fontWeight = FontWeight.Bold)
                        Icon(Icons.Default.Edit, contentDescription = "تعديل اليوم", tint = Green)
                    }
                }
            }
            item {
                val weekHours = week.sumOf { d -> daily[d.format(fmt)].orEmpty().sumOf { it.hours } }
                CardBox { Text("مجموع الأسبوع ${weekIndex + 1}: ${fmtHours(weekHours)} ساعة", fontWeight = FontWeight.Bold, color = Green) }
            }
        }
    }
}

private fun fmtHours(value: Double): String = String.format(Locale.US, "%.2f", value)

@Composable fun StatsScreen(shifts: List<ShiftEntity>, wages: List<WageRateEntity>, currency: String) {
    val year = LocalDate.now().year
    // The reporting year is based on cycle names (Jan–Dec), not Gregorian work-date years.
    val cycles = (1..12).map { month -> LocalDate.of(year, month, 25) }
    val rows = cycles.map { start ->
        val cycleShifts = PayrollCalculator.shiftsInCycle(shifts, start)
        CycleSummary(start, cycleShifts.sumOf { it.hours }, cycleShifts.map { it.workDate }.distinct().size,
            PayrollCalculator.payByCurrency(cycleShifts, wages))
    }
    val yearShifts = rows.flatMap { row -> PayrollCalculator.shiftsInCycle(shifts, row.start) }
    val totalHours = rows.sumOf { it.hours }
    val currencies = rows.flatMap { it.pay.keys }.distinct()
    val totalPay = if (currencies.size <= 1) rows.sumOf { it.pay.values.sum() } else null
    val workDays = yearShifts.map { it.workDate }.distinct().size
    val activeCycles = rows.filter { it.hours > 0 }
    val maxCycle = activeCycles.maxByOrNull { it.hours }
    val minCycle = activeCycles.minByOrNull { it.hours }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        item {
            Text("الإحصائيات السنوية", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("السنة المالية $year • دورات الرواتب من يناير إلى ديسمبر", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { CardBox {
            Metric("مجموع ساعات العمل", "${fmtHours(totalHours)} ساعة")
            Metric("أيام الدوام", workDays.toString())
            Metric("إجمالي المستحقات", totalPay?.let { "${fmtHours(it)} ${currencies.firstOrNull() ?: currency}" } ?: "متعدد العملات؛ راجع كل دورة")
            Metric("متوسط ساعات الدورة", "${fmtHours(totalHours / 12.0)} ساعة")
            Metric("أعلى دورة", maxCycle?.let { "${it.start.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ar"))}: ${fmtHours(it.hours)} ساعة" } ?: "—")
            Metric("أقل دورة نشطة", minCycle?.let { "${it.start.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ar"))}: ${fmtHours(it.hours)} ساعة" } ?: "—")
        } }
        item { CardBox {
            Text("مخطط ساعات العمل حسب دورة الراتب", fontWeight = FontWeight.Bold)
            SimpleBarChart(rows.map { it.hours }, Color(0xFF23845F))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("يناير", style = MaterialTheme.typography.labelSmall); Text("يونيو", style = MaterialTheme.typography.labelSmall); Text("ديسمبر", style = MaterialTheme.typography.labelSmall)
            }
        } }
        item { CardBox {
            Text("مخطط المستحقات المالية", fontWeight = FontWeight.Bold)
            if (currencies.size <= 1) {
                SimpleBarChart(rows.map { row -> row.pay.values.sum() }, Color(0xFF4D83B8))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("يناير", style = MaterialTheme.typography.labelSmall); Text("يونيو", style = MaterialTheme.typography.labelSmall); Text("ديسمبر", style = MaterialTheme.typography.labelSmall)
                }
            } else Text("تم استخدام أكثر من عملة خلال السنة؛ أُخفي المخطط لتجنب مقارنة مبالغ بعملات مختلفة.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
        item { Text("تفاصيل دورات السنة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
        items(rows) { row ->
            CardBox {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${row.start.month.getDisplayName(java.time.format.TextStyle.FULL, Locale("ar"))} $year", fontWeight = FontWeight.Bold)
                        Text("${fmtHours(row.hours)} ساعة • ${row.days} يوم دوام", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(formatPay(row.pay), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private data class CycleSummary(val start: LocalDate, val hours: Double, val days: Int, val pay: Map<String, Double>)

@Composable private fun SimpleBarChart(values: List<Double>, barColor: Color) {
    val axisColor = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(142.dp).padding(vertical = 8.dp)) {
        val maxValue = values.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val gap = 5.dp.toPx()
        val barWidth = ((size.width - gap * (values.size - 1)) / values.size).coerceAtLeast(1f)
        values.forEachIndexed { index, value ->
            val barHeight = (value / maxValue * size.height).toFloat().coerceAtLeast(if (value > 0) 3f else 0f)
            val x = index * (barWidth + gap)
            drawRoundRect(barColor.copy(alpha = if (value > 0) 0.9f else 0.16f),
                topLeft = Offset(x, size.height - barHeight), size = Size(barWidth, barHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
        }
        drawLine(axisColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
    }
}

@Composable fun SettingsScreen(settings: SettingsEntity, wages: List<WageRateEntity>, onSaveSettings: (SettingsEntity) -> Unit, onWage: () -> Unit, onBackup: () -> Unit, onRestore: () -> Unit, onPdf: () -> Unit, onCsv: () -> Unit) {
    var goal by remember(settings.monthlyHourGoal) { mutableStateOf(settings.monthlyHourGoal.toString()) }
    var dark by remember(settings.darkMode) { mutableStateOf(settings.darkMode) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("الإعدادات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        CardBox { Text("هدف ساعات العمل للدورة"); OutlinedTextField(goal, { goal = it }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), suffix = { Text("ساعة") }); Row(verticalAlignment = Alignment.CenterVertically) { Text("الوضع الليلي"); Spacer(Modifier.weight(1f)); Switch(dark, { dark = it }) }; Button(onClick = { onSaveSettings(settings.copy(monthlyHourGoal = goal.toDoubleOrNull()?.coerceAtLeast(1.0) ?: 180.0, darkMode = dark)) }) { Text("حفظ الإعدادات") } }
        CardBox { Text("أجرة ساعة العمل", fontWeight = FontWeight.Bold); Text("${wages.firstOrNull()?.hourlyRate ?: 0.0} ${wages.firstOrNull()?.currency ?: "ل.س"}"); Button(onClick = onWage) { Text("تعديل أجرة الساعة") }; Text("يُحفظ كل تغيير بتاريخ سريانه، وتبقى السجلات السابقة محفوظة.", color = Color.Gray) }
        CardBox {
            Text("التقارير والنسخ الاحتياطي", fontWeight = FontWeight.Bold)
            Text("احفظ نسخة من بياناتك أو استعدها على هذا الجهاز. ملف CSV يفتح باستخدام Excel.", color = Color.Gray)
            Button(onClick = onBackup, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Backup, null); Spacer(Modifier.width(8.dp)); Text("إنشاء نسخة احتياطية") }
            OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Restore, null); Spacer(Modifier.width(8.dp)); Text("استعادة نسخة احتياطية") }
            Divider()
            OutlinedButton(onClick = onPdf, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.PictureAsPdf, null); Spacer(Modifier.width(8.dp)); Text("تصدير تقرير PDF") }
            OutlinedButton(onClick = onCsv, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.TableView, null); Spacer(Modifier.width(8.dp)); Text("تصدير تقرير Excel (CSV)") }
        }
        CardBox { Text("الخصوصية", fontWeight = FontWeight.Bold); Text("لا يحتوي التطبيق على قفل PIN أو بصمة، وفق اختيارك. تبقى البيانات محفوظة محلياً على الهاتف.", color = Color.Gray) }
    }
}

@Composable fun ShiftDialog(date: LocalDate, existing: ShiftEntity?, dayShifts: List<ShiftEntity>, onEdit: (ShiftEntity) -> Unit, onDismiss: () -> Unit, onSave: (LocalDate, Double, String, Long?) -> Unit, onDelete: (Long) -> Unit) {
    var hours by remember(existing?.id) { mutableStateOf(existing?.hours?.toString() ?: "") }; var note by remember(existing?.id) { mutableStateOf(existing?.note ?: "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("تسجيل مناوبة – ${date.format(fmt)}") }, text = { Column { if (dayShifts.isNotEmpty()) { Text("المناوبات المسجلة في هذا اليوم", fontWeight = FontWeight.Bold); dayShifts.forEach { item -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("${item.hours} ساعة", Modifier.weight(1f)); TextButton(onClick = { onEdit(item) }) { Text("تعديل") }; TextButton(onClick = { onDelete(item.id) }) { Text("حذف") } } } }; OutlinedTextField(hours, { hours = it }, label = { Text(if (existing == null) "عدد ساعات المناوبة الجديدة" else "عدد ساعات العمل") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true); OutlinedTextField(note, { note = it }, label = { Text("ملاحظات (اختياري)") }) } }, confirmButton = { TextButton(onClick = { val h = hours.toDoubleOrNull(); if (h != null && h > 0 && h <= 24) onSave(date, h, note, existing?.id) }) { Text("حفظ") } }, dismissButton = { Row { if (existing != null) TextButton(onClick = { onDelete(existing.id) }) { Text("حذف") }; TextButton(onClick = onDismiss) { Text("إلغاء") } } })
}

@Composable fun WageDialog(currencyDefault: String, onDismiss: () -> Unit, onSave: (Double, String, Boolean, Double) -> Unit) {
    var rate by remember { mutableStateOf("") }; var currency by remember { mutableStateOf(currencyDefault) }; var overtime by remember { mutableStateOf(false) }; var multiplier by remember { mutableStateOf("1.5") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("تحديد أجرة الساعة") }, text = { Column { OutlinedTextField(rate, { rate = it }, label = { Text("أجرة الساعة") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)); OutlinedTextField(currency, { currency = it }, label = { Text("العملة") }); Row(verticalAlignment = Alignment.CenterVertically) { Text("تفعيل الأجر الإضافي"); Spacer(Modifier.weight(1f)); Switch(overtime, { overtime = it }) }; if (overtime) OutlinedTextField(multiplier, { multiplier = it }, label = { Text("مضاعف الإضافي (مثلاً 1.5)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) } }, confirmButton = { TextButton(onClick = { val r = rate.toDoubleOrNull(); if (r != null && r >= 0) onSave(r, currency.ifBlank { "ل.س" }, overtime, multiplier.toDoubleOrNull()?.coerceAtLeast(1.0) ?: 1.5) }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}

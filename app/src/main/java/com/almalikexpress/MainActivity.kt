package com.almalikexpress

import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import com.almalikexpress.reminders.ReminderScheduler
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.os.SystemClock
import com.almalikexpress.security.PinStore
import com.almalikexpress.data.ClosureRecord
import com.almalikexpress.data.LocalDatabase
import com.almalikexpress.data.MoneyOperation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ReminderScheduler.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4102)
        }
        val database = LocalDatabase(applicationContext)
        setContent { AlmalikExpressApp(database) }
    }
}

@Composable
private fun AlmalikExpressApp(database: LocalDatabase) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var pinConfigured by remember { mutableStateOf(PinStore.isConfigured(context)) }
    var unlocked by remember { mutableStateOf(!pinConfigured) }
    var backgroundAt by remember { mutableLongStateOf(0L) }

    DisposableEffect(lifecycleOwner, pinConfigured) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> backgroundAt = SystemClock.elapsedRealtime()
                Lifecycle.Event.ON_START -> {
                    if (pinConfigured && backgroundAt > 0L &&
                        SystemClock.elapsedRealtime() - backgroundAt >= 60_000L) {
                        unlocked = false
                    }
                    backgroundAt = 0L
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when {
        !pinConfigured -> PinGateScreen(
            setup = true,
            onSuccess = { pin ->
                PinStore.save(context, pin)
                pinConfigured = true
                unlocked = true
                true
            }
        )
        !unlocked -> PinGateScreen(
            setup = false,
            onSuccess = { pin ->
                val valid = PinStore.verify(context, pin)
                if (valid) unlocked = true
                valid
            },
            canUseBiometric = BiometricManager.from(context)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS,
            onBiometricSuccess = { unlocked = true }
        )
        else -> MainDashboard(database)
    }
}

@Composable
private fun PinGateScreen(setup: Boolean, onSuccess: (String) -> Boolean, canUseBiometric: Boolean = false, onBiometricSuccess: () -> Unit = {}) {
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val context = LocalContext.current
    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF174A73),
        secondary = Color(0xFFC49A35),
        background = Color(0xFFF5F7FA)
    )) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("الملك إكس برس", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(if (setup) "أنشئ رمز حماية من 6 أرقام" else "أدخل رمز الحماية لفتح التطبيق")
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = pin,
                onValueChange = { value -> if (value.length <= 6 && value.all { it.isDigit() }) pin = value; error = "" },
                label = { Text("رمز PIN") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true
            )
            if (setup) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = { value -> if (value.length <= 6 && value.all { it.isDigit() }) confirmation = value; error = "" },
                    label = { Text("تأكيد الرمز") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
            }
            if (error.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = {
                when {
                    pin.length != 6 -> error = "يجب أن يتكون الرمز من 6 أرقام."
                    setup && confirmation != pin -> error = "الرمزان غير متطابقين."
                    else -> if (!onSuccess(pin)) error = "رمز الحماية غير صحيح." else error = ""
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (setup) "حفظ رمز الحماية" else "فتح التطبيق")
            }
            if (!setup && canUseBiometric) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        val activity = context as? FragmentActivity
                        if (activity != null) {
                            val callback = object : BiometricPrompt.AuthenticationCallback() {
                                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                    super.onAuthenticationSucceeded(result)
                                    onBiometricSuccess()
                                }
                            }
                            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(context), callback)
                            val info = BiometricPrompt.PromptInfo.Builder()
                                .setTitle("فتح الملك إكس برس")
                                .setSubtitle("استخدم بصمة الإصبع أو وسيلة التحقق المدعومة")
                                .setNegativeButtonText("استخدام رمز PIN")
                                .build()
                            prompt.authenticate(info)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("فتح بالبصمة") }
            }
            if (setup) {
                Spacer(Modifier.height(8.dp))
                Text("احفظ الرمز جيداً؛ لا توجد خدمة سحابية لاستعادته.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MainDashboard(database: LocalDatabase) {
    var operations by remember { mutableStateOf(database.listOperations()) }
    var showAdd by remember { mutableStateOf(false) }
    var editingOperation by remember { mutableStateOf<MoneyOperation?>(null) }
    var auditOperation by remember { mutableStateOf<MoneyOperation?>(null) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    var refresh by remember { mutableIntStateOf(0) }
    var searchText by remember { mutableStateOf("") }
    var sourceFilter by remember { mutableStateOf("الكل") }
    var directionFilter by remember { mutableStateOf("الكل") }
    var statusFilter by remember { mutableStateOf("الكل") }
    val filteredOperations = operations.filter { op ->
        val q = searchText.trim().lowercase(Locale.getDefault())
        (q.isBlank() || op.person.lowercase(Locale.getDefault()).contains(q) || op.reference.lowercase(Locale.getDefault()).contains(q) || op.amount.toString().contains(q)) &&
        (sourceFilter == "الكل" || op.source == sourceFilter) &&
        (directionFilter == "الكل" || op.direction == directionFilter) &&
        (statusFilter == "الكل" || op.status == statusFilter)
    }
    var todayClosed by remember { mutableStateOf(database.isTodayClosed()) }
    var monthClosed by remember { mutableStateOf(database.isCurrentMonthClosed()) }
    var showMonthCloseConfirmation by remember { mutableStateOf(false) }
    var monthCloseMessage by remember { mutableStateOf("") }
    var showCloseConfirmation by remember { mutableStateOf(false) }
    var closeMessage by remember { mutableStateOf("") }
    fun reload() { operations = database.listOperations(); refresh++ }
    val dailyClosures = remember(refresh) { database.listDailyClosures() }
    val monthlyClosures = remember(refresh) { database.listMonthlyClosures() }

    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF174A73),
        secondary = Color(0xFFC49A35),
        background = Color(0xFFF5F7FA)
    )) {
        Scaffold(
            floatingActionButton = {
                if (!todayClosed && !monthClosed) FloatingActionButton(onClick = { editingOperation = null; showAdd = true }) { Text("+", fontSize = 26.sp) }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 20.dp, bottom = 90.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text("الملك إكس برس", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text("سجل العمليات المالية المحلي", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item { SummaryCard(operations) }
                item { PeriodReportCard(operations) }
                item { ClosureArchiveCard(dailyClosures, monthlyClosures) }
                item {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("الإقفال الشهري", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            if (monthClosed) {
                                Text("تم إقفال هذا الشهر. لا يمكن تعديل عملياته مباشرة.", color = Color(0xFF18794E))
                            } else {
                                Text("يتاح الإقفال في آخر يوم من الشهر، بعد مراجعة العمليات غير المكتملة.")
                                Button(onClick = { showMonthCloseConfirmation = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("مراجعة وإقفال الشهر")
                                }
                            }
                            if (monthCloseMessage.isNotBlank()) Text(monthCloseMessage, color = if (monthClosed) Color(0xFF18794E) else MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        }
                    }
                }
                item {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("الإقفال اليومي", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            if (todayClosed) {
                                Text("تم إقفال هذا اليوم. العمليات محفوظة ولا يمكن تعديلها مباشرة.", color = Color(0xFF18794E))
                            } else {
                                Text("راجع عمليات اليوم والعمليات التي تحتاج مراجعة قبل الإقفال.")
                                Button(onClick = { showCloseConfirmation = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("مراجعة وإقفال اليوم")
                                }
                            }
                            if (closeMessage.isNotBlank()) Text(closeMessage, color = if (todayClosed) Color(0xFF18794E) else MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("المحدد: ${selectedIds.size}", color = MaterialTheme.colorScheme.primary)
                        TextButton(enabled = selectedIds.isNotEmpty(), onClick = {
                            operations.filter { selectedIds.contains(it.id) && it.status == "بانتظار التسليم" }.forEach { database.updateStatus(it.id, "تم التسليم") }
                            selectedIds = emptySet()
                            reload()
                        }) { Text("اعتماد تسليم المحدد") }
                    }
                }
                item {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("البحث والتصفية", fontWeight = FontWeight.Bold)
                            OutlinedTextField(value = searchText, onValueChange = { searchText = it }, modifier = Modifier.fillMaxWidth(), label = { Text("اسم أو رقم حوالة أو مبلغ") }, singleLine = true)
                            Text("المصدر")
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("الكل", "محفظة شلن", "بنك القطيبي", "بنك الكريمي").forEach { value ->
                                    FilterChip(selected = sourceFilter == value, onClick = { sourceFilter = value }, label = { Text(value, fontSize = 10.sp) })
                                }
                            }
                            Text("النوع")
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("الكل", "وارد", "صادر").forEach { value ->
                                    FilterChip(selected = directionFilter == value, onClick = { directionFilter = value }, label = { Text(value) })
                                }
                            }
                            Text("الحالة")
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf("الكل", "بانتظار التسليم", "تم التسليم", "يحتاج مراجعة", "مكرر ملغي").chunked(3).forEach { group ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        group.forEach { value ->
                                            FilterChip(selected = statusFilter == value, onClick = { statusFilter = value }, label = { Text(value, fontSize = 10.sp) })
                                        }
                                    }
                                }
                            }
                            Text("النتائج: ${filteredOperations.size}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("سجل العمليات", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("${filteredOperations.size} عملية", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (filteredOperations.isEmpty()) {
                    item {
                        Card { Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("لا توجد عمليات مسجلة")
                            Text("اضغط + لإضافة أول عملية يدوياً.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } }
                    }
                } else {
                    items(filteredOperations, key = { it.id }) { op ->
                        OperationCard(
                            operation = op,
                            onDelivered = { database.updateStatus(op.id, "تم التسليم"); reload() },
                            onReview = { database.updateStatus(op.id, "يحتاج مراجعة"); reload() },
                            onDuplicate = { database.updateStatus(op.id, "مكرر ملغي"); reload() },
                            onEdit = { editingOperation = op; showAdd = true },
                            selected = selectedIds.contains(op.id),
                            onSelect = { checked -> selectedIds = if (checked) selectedIds + op.id else selectedIds - op.id },
                            onAudit = { auditOperation = op }
                        )
                    }
                }
                item {
                    Text(
                        "البيانات محفوظة على هذا الهاتف فقط. قراءة إشعارات التطبيقات البنكية لم تُفعّل بعد.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp
                    )
                }
            }
        }
        if (showMonthCloseConfirmation) {
            AlertDialog(
                onDismissRequest = { showMonthCloseConfirmation = false },
                title = { Text("تأكيد الإقفال الشهري") },
                text = { Text("سيتم حفظ إجماليات الشهر لكل عملة وعدد العمليات وحالات التسليم، ثم منع تعديل عملياته. راجع العمليات التي تحتاج مراجعة أولاً. هل تريد المتابعة؟") },
                confirmButton = {
                    TextButton(onClick = {
                        showMonthCloseConfirmation = false
                        when (database.closeCurrentMonth()) {
                            "closed" -> { monthClosed = true; monthCloseMessage = "تم حفظ كشف الشهر وإقفاله." }
                            "already_closed" -> { monthClosed = true; monthCloseMessage = "هذا الشهر مقفل بالفعل." }
                            "needs_review" -> monthCloseMessage = "لا يمكن الإقفال: توجد عمليات تحتاج مراجعة."
                            "month_not_ended" -> monthCloseMessage = "الإقفال الشهري متاح في آخر يوم من الشهر فقط."
                            else -> monthCloseMessage = "تعذر إقفال الشهر."
                        }
                        reload()
                    }) { Text("تأكيد الإقفال") }
                },
                dismissButton = { TextButton(onClick = { showMonthCloseConfirmation = false }) { Text("رجوع") } }
            )
        }
        if (showCloseConfirmation) {
            AlertDialog(
                onDismissRequest = { showCloseConfirmation = false },
                title = { Text("تأكيد الإقفال اليومي") },
                text = { Text("سيتم حفظ إجماليات اليوم ومنع التعديل المباشر على عملياته. لا يمكن التراجع عن الإقفال من داخل التطبيق. هل تريد المتابعة؟") },
                confirmButton = {
                    TextButton(onClick = {
                        showCloseConfirmation = false
                        when (database.closeToday()) {
                            "closed" -> { todayClosed = true; closeMessage = "تم حفظ كشف اليوم وإقفاله بنجاح." }
                            "already_closed" -> { todayClosed = true; closeMessage = "هذا اليوم مقفل بالفعل." }
                            "needs_review" -> closeMessage = "لا يمكن الإقفال: توجد عمليات تحتاج مراجعة. عالجها أولاً."
                            else -> closeMessage = "تعذر إقفال اليوم. حاول بعد مراجعة البيانات."
                        }
                        reload()
                    }) { Text("تأكيد الإقفال") }
                },
                dismissButton = { TextButton(onClick = { showCloseConfirmation = false }) { Text("رجوع") } }
            )
        }
        if (auditOperation != null) {
            AuditDialog(
                entries = database.auditFor(auditOperation!!.id),
                edits = database.editAuditFor(auditOperation!!.id),
                onDismiss = { auditOperation = null }
            )
        }
        if (showAdd) {
            AddOperationDialog(
                initial = editingOperation,
                onDismiss = { showAdd = false; editingOperation = null },
                onSave = { direction, source, person, amount, currency, reference, note ->
                    val existing = editingOperation
                    if (existing == null) database.addOperation(direction, source, person, amount, currency, reference, "بانتظار التسليم", note)
                    else database.updateOperation(existing.id, direction, source, person, amount, currency, reference, note)
                    reload()
                    showAdd = false
                    editingOperation = null
                }
            )
        }
    }
}

@Composable
private fun ClosureArchiveCard(daily: List<ClosureRecord>, monthly: List<ClosureRecord>) {
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("أرشيف الإقفالات", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("الكشوف المحفوظة تبقى على هذا الهاتف ولا تتغير عند تسجيل عمليات جديدة.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (daily.isEmpty() && monthly.isEmpty()) Text("لا توجد كشوف مقفلة حتى الآن.")
            if (daily.isNotEmpty()) {
                Text("الكشوف اليومية (" + daily.size + ")", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                daily.forEach { ClosureRecordCard(it) }
            }
            if (monthly.isNotEmpty()) {
                Text("الكشوف الشهرية (" + monthly.size + ")", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                monthly.forEach { ClosureRecordCard(it) }
            }
        }
    }
}

@Composable
private fun ClosureRecordCard(record: ClosureRecord) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(record.periodKey, fontWeight = FontWeight.Bold)
                Text("مقفل", color = Color(0xFF18794E), fontSize = 12.sp)
            }
            listOf("YER" to (record.yerIn to record.yerOut), "SAR" to (record.sarIn to record.sarOut), "USD" to (record.usdIn to record.usdOut)).forEach { (currency, totals) ->
                Text(currency + "  •  وارد: " + money(totals.first) + "  •  صادر: " + money(totals.second), fontSize = 12.sp)
            }
            Text("العمليات: " + record.operationCount + "  •  تم التسليم: " + record.deliveredCount + "  •  بانتظار التسليم: " + record.pendingCount, fontSize = 11.sp)
            if (record.reviewCount > 0 || record.duplicateCount > 0) Text("مراجعة: " + record.reviewCount + "  •  مكرر ملغي: " + record.duplicateCount, fontSize = 11.sp)
            Text("وقت الإقفال: " + SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date(record.closedAt)), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
@Composable
private fun SummaryCard(operations: List<MoneyOperation>) {
    val active = operations.filter { it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("إجماليات السجل", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            listOf("YER" to "الريال اليمني", "SAR" to "الريال السعودي", "USD" to "الدولار الأمريكي").forEach { (code, label) ->
                val incoming = active.filter { it.currency == code && it.direction == "وارد" }.sumOf { it.amount }
                val outgoing = active.filter { it.currency == code && it.direction == "صادر" }.sumOf { it.amount }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, fontWeight = FontWeight.Medium)
                    Text("وارد ${money(incoming)}  |  صادر ${money(outgoing)}", fontSize = 12.sp)
                }
            }
            Divider()
            Text("المسلّم: ${operations.count { it.status == "تم التسليم" }}  •  بانتظار التسليم: ${operations.count { it.status == "بانتظار التسليم" }}")
            Text("تحتاج مراجعة: ${operations.count { it.status == "يحتاج مراجعة" }}  •  مكرر ملغي: ${operations.count { it.status == "مكرر ملغي" }}", fontSize = 12.sp)
        }
    }
}

@Composable
private fun PeriodReportCard(operations: List<MoneyOperation>) {
    val calendar = java.util.Calendar.getInstance()
    calendar.set(java.util.Calendar.HOUR_OF_DAY, 0)
    calendar.set(java.util.Calendar.MINUTE, 0)
    calendar.set(java.util.Calendar.SECOND, 0)
    calendar.set(java.util.Calendar.MILLISECOND, 0)
    val dayStart = calendar.timeInMillis
    calendar.set(java.util.Calendar.DAY_OF_MONTH, 1)
    val monthStart = calendar.timeInMillis
    val valid = operations.filter { it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("التقرير اليومي والشهري", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            listOf("اليوم" to dayStart, "هذا الشهر" to monthStart).forEach { (period, start) ->
                Text(period, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                listOf("YER", "SAR", "USD").forEach { code ->
                    val rows = valid.filter { it.currency == code && it.createdAt >= start }
                    val incoming = rows.filter { it.direction == "وارد" }.sumOf { it.amount }
                    val outgoing = rows.filter { it.direction == "صادر" }.sumOf { it.amount }
                    Text("$code  •  وارد: ${money(incoming)}  •  صادر: ${money(outgoing)}  •  العمليات: ${rows.size}", fontSize = 12.sp)
                }
            }
            Text("تقرير مبدئي حسب تاريخ تسجيل العملية؛ لا يشمل المكرر الملغي أو العمليات التي تحتاج مراجعة.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun OperationCard(
    operation: MoneyOperation,
    onDelivered: () -> Unit,
    onReview: () -> Unit,
    onDuplicate: () -> Unit,
    onEdit: () -> Unit,
    selected: Boolean,
    onSelect: (Boolean) -> Unit,
    onAudit: () -> Unit
) {
    val date = remember(operation.createdAt) {
        SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date(operation.createdAt))
    }
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = selected, enabled = operation.status == "بانتظار التسليم", onCheckedChange = onSelect)
                    Text(operation.source, fontWeight = FontWeight.Bold)
                }
                Text(operation.status, color = if (operation.status == "تم التسليم") Color(0xFF18794E) else MaterialTheme.colorScheme.primary)
            }
            Text("${operation.direction} • ${operation.person}", fontSize = 15.sp)
            Text("${money(operation.amount)} ${operation.currency}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (operation.reference.isNotBlank()) Text("رقم الحوالة: ${operation.reference}", fontSize = 12.sp)
            if (operation.note.isNotBlank()) Text(operation.note, fontSize = 12.sp)
            Text("تاريخ التسجيل: $date", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            operation.deliveredAt?.let { delivered ->
                val deliveredDate = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date(delivered))
                Text("تاريخ التسليم: $deliveredDate", fontSize = 11.sp, color = Color(0xFF18794E))
            }
            if (operation.status != "مكرر ملغي") {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onEdit) { Text("تعديل") }
                    TextButton(onClick = onAudit) { Text("السجل") }
                    if (operation.status != "تم التسليم") TextButton(onClick = onDelivered) { Text("تم التسليم") }
                    TextButton(onClick = onReview) { Text("مراجعة") }
                    TextButton(onClick = onDuplicate) { Text("مكرر ملغي") }
                }
            }
        }
    }
}

@Composable
private fun AuditDialog(
    entries: List<com.almalikexpress.data.AuditEntry>,
    edits: List<com.almalikexpress.data.EditAuditEntry>,
    onDismiss: () -> Unit
) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("سجل مراجعة العملية") }, text = {
        if (entries.isEmpty() && edits.isEmpty()) Text("لا توجد تغييرات مسجلة على هذه العملية.")
        else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (entries.isNotEmpty()) Text("تغييرات الحالة", fontWeight = FontWeight.Bold)
            entries.forEach { entry ->
                val date = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(entry.changedAt))
                Text("${entry.oldStatus} ← ${entry.newStatus}")
                Text(date, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Divider()
            }
            if (edits.isNotEmpty()) Text("تعديلات البيانات", fontWeight = FontWeight.Bold)
            edits.forEach { edit ->
                val date = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(edit.changedAt))
                Text(edit.fieldName, fontWeight = FontWeight.Medium)
                Text("${edit.oldValue} ← ${edit.newValue}", fontSize = 12.sp)
                Text(date, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Divider()
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } })
}

@Composable
private fun AddOperationDialog(
    initial: MoneyOperation?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Double, String, String, String) -> Unit
) {
    var direction by remember(initial?.id) { mutableStateOf(initial?.direction ?: "وارد") }
    var source by remember(initial?.id) { mutableStateOf(initial?.source ?: "محفظة شلن") }
    var person by remember(initial?.id) { mutableStateOf(initial?.person ?: "") }
    var amount by remember(initial?.id) { mutableStateOf(initial?.amount?.toString() ?: "") }
    var currency by remember(initial?.id) { mutableStateOf(initial?.currency ?: "YER") }
    var reference by remember(initial?.id) { mutableStateOf(initial?.reference ?: "") }
    var note by remember(initial?.id) { mutableStateOf(initial?.note ?: "") }
    var error by remember { mutableStateOf("") }
    val sources = listOf("محفظة شلن", "بنك القطيبي", "بنك الكريمي")
    val currencies = listOf("YER", "SAR", "USD")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "إضافة عملية" else "تعديل العملية") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = direction == "وارد", onClick = { direction = "وارد" }, label = { Text("وارد") })
                    FilterChip(selected = direction == "صادر", onClick = { direction = "صادر" }, label = { Text("صادر") })
                }
                Text("المصدر", fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    sources.forEach { s -> FilterChip(selected = source == s, onClick = { source = s }, label = { Text(s, fontSize = 10.sp) }) }
                }
                OutlinedTextField(value = person, onValueChange = { person = it }, label = { Text("اسم المرسل أو المستفيد") }, singleLine = true)
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("المبلغ") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    currencies.forEach { c -> FilterChip(selected = currency == c, onClick = { currency = c }, label = { Text(c) }) }
                }
                OutlinedTextField(value = reference, onValueChange = { reference = it }, label = { Text("رقم الحوالة / المرجع") }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("ملاحظات (اختياري)") }, singleLine = true)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsed = amount.trim().replace(",", "").toDoubleOrNull()
                when {
                    person.isBlank() -> error = "أدخل اسم المرسل أو المستفيد."
                    parsed == null || parsed <= 0.0 -> error = "أدخل مبلغاً صحيحاً أكبر من صفر."
                    else -> onSave(direction, source, person.trim(), parsed, currency, reference.trim(), note.trim())
                }
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

private fun money(value: Double): String = String.format(Locale.US, "%,.2f", value)

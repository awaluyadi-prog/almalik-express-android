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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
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
import com.almalikexpress.security.MerchantProfileStore
import com.almalikexpress.data.ClosureRecord
import com.almalikexpress.data.LocalDatabase
import com.almalikexpress.data.MoneyOperation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private var localDatabase: LocalDatabase? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ReminderScheduler.schedule(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4102)
        }
        val database = LocalDatabase(applicationContext)
        localDatabase = database
        setContent { AlmalikExpressApp(database) }
    }

    override fun onDestroy() {
        localDatabase?.close()
        localDatabase = null
        super.onDestroy()
    }
}

@Composable
private fun AlmalikExpressApp(database: LocalDatabase) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var profileConfigured by remember { mutableStateOf(MerchantProfileStore.isConfigured(context)) }
    var editingProfile by remember { mutableStateOf(false) }
    var pinConfigured by remember { mutableStateOf(PinStore.isConfigured(context)) }
    var unlocked by remember { mutableStateOf(!pinConfigured) }
    var backgroundAt by remember { mutableLongStateOf(0L) }
    var dashboardRefresh by remember { mutableIntStateOf(0) }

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
                Lifecycle.Event.ON_RESUME -> dashboardRefresh++
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    when {
        !profileConfigured -> MerchantProfileScreen(
            required = true,
            onCancel = {},
            onSaved = { profileConfigured = MerchantProfileStore.isConfigured(context) }
        )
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
        editingProfile -> MerchantProfileScreen(
            required = false,
            onCancel = { editingProfile = false },
            onSaved = { editingProfile = false }
        )
        else -> MainDashboard(database, dashboardRefresh) { editingProfile = true }
    }
    }
}

@Composable
private fun BrandMark() {
    Image(
        painter = painterResource(id = R.drawable.ic_launcher_foreground),
        contentDescription = "شعار ملك الكيف",
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun PinGateScreen(setup: Boolean, onSuccess: (String) -> Boolean, canUseBiometric: Boolean = false, onBiometricSuccess: () -> Unit = {}) {
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val context = LocalContext.current
    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF142B4D),
        secondary = Color(0xFFC49A45),
        background = Color(0xFFF7F7F4)
    )) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(76.dp)) {
                BrandMark()
            }
            Spacer(Modifier.height(10.dp))
            Text("ملك الكيف", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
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
                                .setTitle("فتح ملك الكيف")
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
                Text("احفظ الرمز جيداً؛ لا توجد خدمة سحابية لاستعادته.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}


@Composable
private fun MerchantProfileScreen(required: Boolean, onCancel: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(MerchantProfileStore.name(context)) }
    var phone by remember { mutableStateOf(MerchantProfileStore.phone(context)) }
    var email by remember { mutableStateOf(MerchantProfileStore.email(context)) }
    var error by remember { mutableStateOf("") }
    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF142B4D),
        secondary = Color(0xFFC49A45),
        background = Color(0xFFF7F7F4)
    )) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("ملك الكيف", fontSize = 27.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            Text(if (required) "بيانات التاجر - الإعداد الأول" else "تعديل بيانات التاجر", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(value = name, onValueChange = { name = it; error = "" }, label = { Text("اسم التاجر (مطلوب)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("رقم الهاتف (اختياري)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("البريد الإلكتروني (اختياري)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (error.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    when {
                        name.isBlank() -> error = "اسم التاجر مطلوب."
                        !MerchantProfileStore.save(context, name, phone, email) -> error = "تعذر حفظ البيانات محلياً؛ حاول مرة أخرى."
                        else -> onSaved()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("حفظ البيانات") }
            if (!required) {
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("إلغاء") }
            }
            Text("تُحفظ البيانات على هذا الهاتف فقط، دون ربط بحساب أو خدمة سحابية.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChangePinDialog(onDismiss: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تغيير رمز الحماية") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = oldPin,
                    onValueChange = { if (it.length <= 6 && it.all { digit -> digit.isDigit() }) oldPin = it },
                    label = { Text("رمز PIN الحالي") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all { digit -> digit.isDigit() }) newPin = it },
                    label = { Text("رمز PIN الجديد") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = { if (it.length <= 6 && it.all { digit -> digit.isDigit() }) confirmation = it },
                    label = { Text("تأكيد الرمز الجديد") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    !PinStore.verify(context, oldPin) -> error = "رمز الحماية الحالي غير صحيح."
                    newPin.length != 6 -> error = "يجب أن يتكون الرمز الجديد من 6 أرقام."
                    newPin == oldPin -> error = "اختر رمزاً جديداً مختلفاً عن الرمز الحالي."
                    confirmation != newPin -> error = "تأكيد الرمز الجديد غير مطابق."
                    else -> runCatching { PinStore.save(context, newPin) }
                        .onSuccess { onSaved() }
                        .onFailure { error = it.message ?: "تعذر حفظ رمز الحماية." }
                }
            }) { Text("حفظ الرمز الجديد") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

@Composable
private fun MainDashboard(database: LocalDatabase, externalRefresh: Int = 0, onEditProfile: () -> Unit = {}) {
    var rows by remember { mutableStateOf(database.listOperations()) }
    var inboxRows by remember { mutableStateOf(database.listUnparsedNotifications()) }
    var prefillSource by remember { mutableStateOf("محفظة شلن") }
    var prefillNote by remember { mutableStateOf("") }
    var pendingInboxId by remember { mutableStateOf<Long?>(null) }
    var page by remember { mutableStateOf("الرئيسية") }
    var add by remember { mutableStateOf(false) }
    var addDirection by remember { mutableStateOf("وارد") }
    var editing by remember { mutableStateOf<MoneyOperation?>(null) }
    var audit by remember { mutableStateOf<MoneyOperation?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var todayClosed by remember { mutableStateOf(database.isTodayClosed()) }
    var monthClosed by remember { mutableStateOf(database.isCurrentMonthClosed()) }
    var confirmDay by remember { mutableStateOf(false) }
    var confirmMonth by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var selectedStatus by remember { mutableStateOf("الكل") }
    var selectedSource by remember { mutableStateOf("كل المصادر") }
    var statusMenu by remember { mutableStateOf(false) }
    var sourceMenu by remember { mutableStateOf(false) }
    val selectedOperationIds = remember { mutableStateOf(setOf<Long>()) }
    var confirmBulkDelivery by remember { mutableStateOf(false) }
    var changePinDialog by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<MoneyOperation?>(null) }
    val context = LocalContext.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()
    val navigationPages = listOf("الرئيسية", "الوارد", "الصادر", "المراجعة والتعديل", "سجل العمليات", "التقارير", "الإقفالات", "الأرشيف", "الإعدادات")

    BackHandler(enabled = true) {
        when {
            confirmExit -> confirmExit = false
            deleteTarget != null -> deleteTarget = null
            add -> { add = false; editing = null }
            audit != null -> audit = null
            changePinDialog -> changePinDialog = false
            confirmBulkDelivery -> confirmBulkDelivery = false
            confirmDay -> confirmDay = false
            confirmMonth -> confirmMonth = false
            statusMenu -> statusMenu = false
            sourceMenu -> sourceMenu = false
            page != "الرئيسية" -> page = "الرئيسية"
            else -> confirmExit = true
        }
    }
    fun reload() { rows = database.listOperations(); inboxRows = database.listUnparsedNotifications(); refresh++ }
    LaunchedEffect(externalRefresh, page) { reload() }
    fun changeStatus(id: Long, status: String) {
        val changed = database.updateStatus(id, status)
        message = if (changed) "تم تحديث حالة العملية." else "لم يتم التحديث؛ قد تكون الفترة مقفلة أو أن تغيير الحالة غير مسموح."
        reload()
    }
    val daily = remember(refresh) { database.listDailyClosures() }
    val monthly = remember(refresh) { database.listMonthlyClosures() }
    val yearly = remember(monthly) {
        monthly.groupBy { it.periodKey.substringBefore("-") }
            .filterValues { records -> records.map { it.periodKey }.distinct().size == 12 }
            .map { (year, records) ->
                ClosureRecord(
                    periodKey = year,
                    periodType = "سنوي",
                    yerIn = records.sumOf { it.yerIn },
                    yerOut = records.sumOf { it.yerOut },
                    sarIn = records.sumOf { it.sarIn },
                    sarOut = records.sumOf { it.sarOut },
                    usdIn = records.sumOf { it.usdIn },
                    usdOut = records.sumOf { it.usdOut },
                    operationCount = records.sumOf { it.operationCount },
                    deliveredCount = records.sumOf { it.deliveredCount },
                    pendingCount = records.sumOf { it.pendingCount },
                    reviewCount = records.sumOf { it.reviewCount },
                    duplicateCount = records.sumOf { it.duplicateCount },
                    closedAt = records.maxOf { it.closedAt }
                )
            }.sortedByDescending { it.periodKey }
    }
    val closingCalendar = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val todayStart = closingCalendar.timeInMillis
    val tomorrowStart = (closingCalendar.clone() as java.util.Calendar).apply {
        add(java.util.Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis
    val monthStart = (closingCalendar.clone() as java.util.Calendar).apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis
    val nextMonthStart = (closingCalendar.clone() as java.util.Calendar).apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
        add(java.util.Calendar.MONTH, 1)
    }.timeInMillis
    val todayRows = rows.filter { it.createdAt >= todayStart && it.createdAt < tomorrowStart }
    val monthRows = rows.filter { it.createdAt >= monthStart && it.createdAt < nextMonthStart }
    val todayReviewRows = todayRows.filter { it.status == "يحتاج مراجعة" }
    val monthReviewRows = monthRows.filter { it.status == "يحتاج مراجعة" }
    val todayInboxCount = inboxRows.count { it.receivedAt >= todayStart && it.receivedAt < tomorrowStart }
    val monthInboxCount = inboxRows.count { it.receivedAt >= monthStart && it.receivedAt < nextMonthStart }
    val visible = rows.filter { op ->
        (page != "الوارد" || op.direction == "وارد") &&
        (page != "الصادر" || op.direction == "صادر") &&
        (page != "المراجعة والتعديل" || op.status == "يحتاج مراجعة") &&
        (page != "سجل العمليات" || (
            (searchQuery.isBlank() || listOf(op.person, op.reference, op.source, op.note, op.amount.toString()).any { it.contains(searchQuery.trim(), ignoreCase = true) }) &&
            (selectedStatus == "الكل" || op.status == selectedStatus) &&
            (selectedSource == "كل المصادر" || op.source == selectedSource)
        ))
    }
    MaterialTheme(colorScheme = lightColorScheme(
        primary = Color(0xFF142B4D),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE7EDF2),
        onPrimaryContainer = Color(0xFF142B4D),
        secondary = Color(0xFFC49A45),
        onSecondary = Color(0xFF26364D),
        tertiary = Color(0xFFC49A45),
        background = Color(0xFFF7F7F4),
        onBackground = Color(0xFF26364D),
        surface = Color.White,
        onSurface = Color(0xFF26364D),
        surfaceVariant = Color(0xFFF0F3F8),
        onSurfaceVariant = Color(0xFF65748B),
        outline = Color(0xFFDCCDA8),
        error = Color(0xFFB54747)
    )) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = Color.White,
                    drawerContentColor = Color(0xFF26364D)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = Color(0xFF142B4D),
                            modifier = Modifier.size(58.dp)
                        ) {
                            BrandMark()
                        }
                        Text("ملك الكيف", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Color(0xFF142B4D))
                        Text("إدارة العمليات والحسابات", fontSize = 13.sp, color = Color(0xFF647989))
                    }
                    HorizontalDivider(color = Color(0xFFE4EBF0), thickness = 1.dp)
                    navigationPages.forEach { destination ->
                        NavigationDrawerItem(
                            label = {
                                val mark = when (destination) {
                                    "الرئيسية" -> "⌂"
                                    "الوارد" -> "↓"
                                    "الصادر" -> "↑"
                                    "المراجعة والتعديل" -> "✓"
                                    "سجل العمليات" -> "▤"
                                    "التقارير" -> "▥"
                                    "الإقفالات" -> "▣"
                                    "الأرشيف" -> "▧"
                                    else -> "⚙"
                                }
                                Text("$mark   $destination", fontWeight = if (page == destination) FontWeight.Bold else FontWeight.Normal)
                            },
                            selected = page == destination,
                            onClick = {
                                page = destination
                                drawerScope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(horizontal = 10.dp),
                            colors = NavigationDrawerItemDefaults.colors(
                                selectedContainerColor = Color(0xFFE7F0F5),
                                selectedTextColor = Color(0xFF142B4D),
                                unselectedTextColor = Color(0xFF65748B),
                                selectedIconColor = Color(0xFFC49A45)
                            )
                        )
                    }
                }
            }
        ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            floatingActionButton = {
            if (page == "الوارد" || page == "الصادر" || page == "سجل العمليات") {
                if (!todayClosed && !monthClosed) FloatingActionButton(onClick = {
                    editing = null; addDirection = if (page == "الصادر") "صادر" else "وارد"; add = true
                }) { Text("+", fontSize = 26.sp) }
            }
        }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 16.dp, bottom = 90.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("ملك الكيف", fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF142B4D))
                            Text("العميل: ${MerchantProfileStore.name(context)}", fontSize = 13.sp, color = Color(0xFF8A6A1F), fontWeight = FontWeight.SemiBold)
                            Text(page, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(shape = MaterialTheme.shapes.medium, color = Color(0xFF142B4D), modifier = Modifier.size(42.dp)) {
                                BrandMark()
                            }
                            TextButton(onClick = { drawerScope.launch { drawerState.open() } }) { Text("☰ القائمة", color = Color(0xFF142B4D), fontWeight = FontWeight.Bold) }
                        }
                    }
                }
                if (page == "الرئيسية") {
                    item { SummaryCard(rows) }
                    item {
                        Text("آخر العمليات", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        rows.take(3).forEach { op ->
                            OperationCard(op,
                                { changeStatus(op.id, "تم التسليم") },
                                { if (op.status == "يحتاج مراجعة") changeStatus(op.id, "بانتظار التسليم") else changeStatus(op.id, "يحتاج مراجعة") },
                                { changeStatus(op.id, "مكرر ملغي") },
                                { editing = op; addDirection = op.direction; add = true },
                                (op.id in selectedOperationIds.value), { checked -> selectedOperationIds.value = if (checked) selectedOperationIds.value + op.id else selectedOperationIds.value - op.id }, { audit = op }, { deleteTarget = op }, canDelete = database.canDeleteOperation(op.id))
                        }
                        if (rows.isEmpty()) Text("لا توجد عمليات مسجلة بعد.")
                    }
                    item {
                        Text("تسجيل العمليات", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { page = "الوارد" },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF142B4D), contentColor = Color.White)
                            ) { Text("↓  إدخال وارد") }
                            Button(
                                onClick = { page = "الصادر" },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDAB45A), contentColor = Color(0xFF26364D))
                            ) { Text("↑  تسجيل صادر") }
                        }
                    }
                }
                if (page == "المراجعة والتعديل") {
                    item {
                        Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("المراجعة والتعديل", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text("أكمل البيانات الناقصة واحفظ؛ إذا أصبحت العملية مكتملة وغير مكررة فستُعتمد تلقائياً وتنتقل إلى سجل العمليات. إذا بقي تعارض أو نقص فستظل للمراجعة.")
                                Text("عدد العمليات التي تحتاج مراجعة: ${visible.size}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                            }
                        }
                    }
                    if (visible.isEmpty() && inboxRows.isEmpty()) item { Text("لا توجد حوالات أو إشعارات تحتاج إلى مراجعة حالياً.") }
                    else items(visible, key = { it.id }) { op ->
                        OperationCard(op,
                            { },
                            { changeStatus(op.id, "بانتظار التسليم") },
                            { changeStatus(op.id, "مكرر ملغي") },
                            { editing = op; addDirection = op.direction; add = true },
                            false, {}, { audit = op }, { deleteTarget = op }, canDelete = database.canDeleteOperation(op.id))
                    }
                    if (inboxRows.isNotEmpty()) {
                        item { Text("إشعارات مالية لم يكتمل تحليلها", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                        items(inboxRows, key = { "inbox-${it.id}" }) { alert ->
                            Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text(alert.source, fontWeight = FontWeight.Bold)
                                    Text(alert.reason, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                                    Text(alert.rawText, fontSize = 13.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = {
                                            editing = null
                                            pendingInboxId = alert.id
                                            prefillSource = alert.source
                                            prefillNote = "إشعار أصلي يحتاج استكمال البيانات:\n${alert.rawText}"
                                            addDirection = ""
                                            add = true
                                        }) { Text("استكمال كعملية") }

                                    }
                                }
                            }
                        }
                    }
                }
                if (page == "الوارد" || page == "الصادر" || page == "سجل العمليات") {
                    item { Text(if (page == "الوارد") "سجل الوارد" else if (page == "الصادر") "سجل الصادر" else "جميع العمليات", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                    if (page == "الوارد" || page == "الصادر") {
                        item { SourceSummaryCard(visible, if (page == "الوارد") "ملخص الوارد حسب المصدر" else "ملخص الصادر حسب المصدر") }
                    }
                    if (page == "سجل العمليات") {
                        item {
                            val eligibleSelected = selectedOperationIds.value.filter { id ->
                                rows.any { it.id == id && it.status == "بانتظار التسليم" }
                            }.toSet()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("المحدد للتسليم: ${eligibleSelected.size}", fontWeight = FontWeight.SemiBold)
                                Button(
                                    onClick = { confirmBulkDelivery = true },
                                    enabled = eligibleSelected.isNotEmpty() && eligibleSelected.size == selectedOperationIds.value.size
                                ) { Text("تأكيد تسليم المحدد") }
                            }
                            Text("حدد مربعات الحوالات التي بانتظار التسليم فقط.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        item {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("بحث بالاسم أو رقم الحوالة أو المصدر أو الملاحظات") },
                                singleLine = true
                            )
                        }
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { statusMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("الحالة: $selectedStatus") }
                                    DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                                        listOf("الكل", "بانتظار التسليم", "تم التسليم", "يحتاج مراجعة", "مكرر ملغي").forEach { value ->
                                            DropdownMenuItem(text = { Text(value) }, onClick = { selectedStatus = value; statusMenu = false })
                                        }
                                    }
                                }
                                Box(Modifier.weight(1f)) {
                                    OutlinedButton(onClick = { sourceMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(selectedSource) }
                                    DropdownMenu(expanded = sourceMenu, onDismissRequest = { sourceMenu = false }) {
                                        (listOf("كل المصادر") + rows.map { it.source }.distinct().sorted()).forEach { value ->
                                            DropdownMenuItem(text = { Text(value) }, onClick = { selectedSource = value; sourceMenu = false })
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            TextButton(onClick = { searchQuery = ""; selectedStatus = "الكل"; selectedSource = "كل المصادر" }) { Text("مسح البحث والتصفية") }
                            Text("عدد النتائج: ${visible.size}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (visible.isEmpty()) item { Text("لا توجد عمليات مطابقة للبحث أو التصفية.") }
                    else items(visible, key = { it.id }) { op ->
                        OperationCard(op,
                            { changeStatus(op.id, "تم التسليم") },
                            { changeStatus(op.id, "يحتاج مراجعة") },
                            { changeStatus(op.id, "مكرر ملغي") },
                            { editing = op; addDirection = op.direction; add = true },
                            false, {}, { audit = op }, { deleteTarget = op }, canDelete = database.canDeleteOperation(op.id), showSelection = true)
                    }
                }
                if (page == "التقارير") {
                    item { PeriodReportCard(rows) }
                    item { ReportHistoryCard(daily, monthly, rows) }
                }
                if (page == "الأرشيف") item { ClosureArchiveCard(daily, monthly, yearly) }
                if (page == "الإقفالات") {
                    item {
                        Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("الإقفال اليومي", fontWeight = FontWeight.Bold)
                            Text(if (todayClosed) "تم إقفال اليوم." else "ملخص عمليات اليوم قبل الإقفال.")
                            listOf("YER", "SAR", "USD").forEach { code ->
                                val period = todayRows.filter { it.currency == code && it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
                                Text("$code  •  وارد: ${money(period.filter { it.direction == "وارد" }.sumOf { it.amount })}  •  صادر: ${money(period.filter { it.direction == "صادر" }.sumOf { it.amount })}", fontSize = 13.sp)
                            }
                            Text("العمليات: ${todayRows.count { it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }}  •  المسلّمة: ${todayRows.count { it.status == "تم التسليم" }}  •  المعلقة: ${todayRows.count { it.status == "بانتظار التسليم" }}")
                            Text("تحتاج مراجعة: ${todayReviewRows.size}  •  إشعارات ناقصة: $todayInboxCount  •  مكرر ملغي: ${todayRows.count { it.status == "مكرر ملغي" }}", fontSize = 13.sp)
                            todayReviewRows.take(5).forEach { Text("• ${it.person}: ${it.note}", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                            if (todayReviewRows.isNotEmpty() || todayInboxCount > 0) {
                                TextButton(onClick = { page = "المراجعة والتعديل" }) { Text("فتح المراجعة لمعالجة الموانع") }
                            }
                            if (!todayClosed) Button(onClick = { confirmDay = true }, enabled = todayReviewRows.isEmpty() && todayInboxCount == 0) { Text("مراجعة وإقفال اليوم") }
                            Text(message)
                        } }
                    }
                    item {
                        Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("الإقفال الشهري", fontWeight = FontWeight.Bold)
                            Text(if (monthClosed) "تم إقفال الشهر." else "ملخص عمليات الشهر؛ الإقفال متاح في آخر يوم منه.")
                            listOf("YER", "SAR", "USD").forEach { code ->
                                val period = monthRows.filter { it.currency == code && it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
                                Text("$code  •  وارد: ${money(period.filter { it.direction == "وارد" }.sumOf { it.amount })}  •  صادر: ${money(period.filter { it.direction == "صادر" }.sumOf { it.amount })}", fontSize = 13.sp)
                            }
                            Text("العمليات: ${monthRows.count { it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }}  •  المسلّمة: ${monthRows.count { it.status == "تم التسليم" }}  •  المعلقة: ${monthRows.count { it.status == "بانتظار التسليم" }}")
                            Text("تحتاج مراجعة: ${monthReviewRows.size}  •  إشعارات ناقصة: $monthInboxCount  •  مكرر ملغي: ${monthRows.count { it.status == "مكرر ملغي" }}", fontSize = 13.sp)
                            monthReviewRows.take(5).forEach { Text("• ${it.person}: ${it.note}", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
                            if (monthReviewRows.isNotEmpty() || monthInboxCount > 0) {
                                TextButton(onClick = { page = "المراجعة والتعديل" }) { Text("فتح المراجعة لمعالجة الموانع") }
                            }
                            if (!monthClosed) Button(onClick = { confirmMonth = true }, enabled = monthReviewRows.isEmpty() && monthInboxCount == 0) { Text("مراجعة وإقفال الشهر") }
                        } }
                    }
                }
                if (page == "الإعدادات") item {
                    val key = "enabled_notification_listeners"
                    val component = context.packageName + "/com.almalikexpress.notifications.BankNotificationListener"
                    val enabled = android.provider.Settings.Secure.getString(context.contentResolver, key)?.contains(component) == true
                    Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("بيانات التاجر", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("الاسم: ${MerchantProfileStore.name(context)}")
                        if (MerchantProfileStore.phone(context).isNotBlank()) Text("الهاتف: ${MerchantProfileStore.phone(context)}")
                        if (MerchantProfileStore.email(context).isNotBlank()) Text("البريد الإلكتروني: ${MerchantProfileStore.email(context)}")
                        OutlinedButton(onClick = onEditProfile, modifier = Modifier.fillMaxWidth()) { Text("تعديل بيانات التاجر") }
                        Divider()
                        Text("قارئ إشعارات الهاتف", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(if (enabled) "إذن قراءة الإشعارات مفعّل." else "إذن قراءة الإشعارات غير مفعّل.")
                        Button(onClick = { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) { Text("فتح إعدادات صلاحية الإشعارات") }
                        Text("لتحسين استمرار الالتقاط في الخلفية، اجعل استخدام البطارية للتطبيق غير مقيّد من إعدادات الهاتف.", fontSize = 13.sp)
                        OutlinedButton(onClick = {
                            val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = android.net.Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        }, modifier = Modifier.fillMaxWidth()) { Text("إعداد تشغيل التطبيق في الخلفية والبطارية") }
                        Divider()
                        Text("حماية التطبيق", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("قفل تلقائي بعد دقيقة من انتقال التطبيق إلى الخلفية. البصمة متاحة إذا كان الهاتف يدعمها.")
                        Button(onClick = { changePinDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("تغيير رمز الحماية") }
                        Text("لا توجد خدمة سحابية لاستعادة رمز PIN؛ احتفظ به في مكان آمن.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                        Text("قراءة إشعارات محفظة شلن وبنك الشرق اليمني وبنك الكريمي تحتاج اختباراً عملياً على الهاتف.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    } }
                }
            }
        }
        if (confirmExit) AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("الخروج من ملك الكيف") },
            text = { Text("هل تريد إغلاق التطبيق الآن؟") },
            confirmButton = {
                TextButton(onClick = {
                    confirmExit = false
                    (context as? android.app.Activity)?.finish()
                }) { Text("خروج") }
            },
            dismissButton = {
                TextButton(onClick = { confirmExit = false }) { Text("إلغاء") }
            }
        )
        if (deleteTarget != null) AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("حذف العملية") },
            text = { Text("هل تريد حذف عملية ${deleteTarget!!.person} بمبلغ ${money(deleteTarget!!.amount)} ${deleteTarget!!.currency}؟ لا يمكن التراجع عن الحذف.") },
            confirmButton = {
                TextButton(onClick = {
                    val target = deleteTarget
                    deleteTarget = null
                    val deleted = target?.let { database.deleteOperation(it.id) } == true
                    message = if (deleted) "تم حذف العملية وتحديث السجل." else "تعذر الحذف؛ قد تكون العملية ضمن إقفال يومي أو شهري معتمد."
                    reload()
                }) { Text("تأكيد الحذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("إلغاء") } }
        )
        if (confirmBulkDelivery) AlertDialog(
            onDismissRequest = { confirmBulkDelivery = false },
            title = { Text("تأكيد التسليم الجماعي") },
            text = { Text("سيتم اعتماد تسليم ${selectedOperationIds.value.size} حوالة محددة وتسجيل وقت واحد للتسليم. لا يمكن التراجع عن هذا الإجراء من هذه النافذة.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmBulkDelivery = false
                    val count = database.markDeliveredBatch(selectedOperationIds.value)
                    message = if (count > 0) "تم اعتماد تسليم $count حوالة وتسجيلها في سجل المراجعة." else "لم يتم التسليم؛ تحقق من الحالات أو الإقفالات."
                    selectedOperationIds.value = emptySet()
                    reload()
                }) { Text("اعتماد التسليم") }
            },
            dismissButton = { TextButton(onClick = { confirmBulkDelivery = false }) { Text("رجوع") } }
        )
        if (confirmDay) AlertDialog(onDismissRequest = { confirmDay = false }, title = { Text("إقفال اليوم") }, text = { Text("هل تريد حفظ كشف اليوم وإقفاله؟") },
            confirmButton = { TextButton(onClick = { confirmDay = false; val r = database.closeToday(); todayClosed = r == "closed" || r == "already_closed"; message = when(r) { "closed" -> "تم إقفال اليوم."; "already_closed" -> "اليوم مقفل بالفعل."; "month_closed" -> "الشهر مقفل بالفعل، ولا يمكن إنشاء إقفال يومي جديد داخله."; "needs_review" -> "توجد عمليات تحتاج مراجعة."; else -> "تعذر الإقفال." }; reload() }) { Text("تأكيد") } },
            dismissButton = { TextButton(onClick = { confirmDay = false }) { Text("إلغاء") } })
        if (confirmMonth) AlertDialog(onDismissRequest = { confirmMonth = false }, title = { Text("إقفال الشهر") }, text = { Text("هل تريد حفظ كشف الشهر وإقفاله؟") },
            confirmButton = { TextButton(onClick = { confirmMonth = false; val r = database.closeCurrentMonth(); monthClosed = r == "closed" || r == "already_closed"; message = when(r) { "closed" -> "تم إقفال الشهر."; "already_closed" -> "الشهر مقفل بالفعل."; "needs_review" -> "توجد عمليات تحتاج مراجعة."; "month_not_ended" -> "الإقفال متاح في آخر يوم من الشهر."; else -> "تعذر الإقفال." }; reload() }) { Text("تأكيد") } },
            dismissButton = { TextButton(onClick = { confirmMonth = false }) { Text("إلغاء") } })
        if (audit != null) AuditDialog(database.auditFor(audit!!.id), database.editAuditFor(audit!!.id)) { audit = null }
        if (changePinDialog) ChangePinDialog(
            onDismiss = { changePinDialog = false },
            onSaved = { changePinDialog = false; message = "تم تغيير رمز الحماية." }
        )
        if (add) AddOperationDialog(initial = editing, defaultDirection = addDirection,
            defaultSource = prefillSource, initialNote = prefillNote, requireReference = pendingInboxId != null,
            onDismiss = { add = false; editing = null; pendingInboxId = null; prefillNote = "" },
            onSave = { d, src, person, amount, currency, ref, note, createdAt ->
                if (editing == null) {
                    val inboxId = pendingInboxId
                    runCatching {
                        database.addOperation(d, src, person, amount, currency, ref,
                            if (ref.isBlank()) "يحتاج مراجعة" else "بانتظار التسليم", note, createdAt)
                    }.onSuccess {
                        message = "تم اعتماد العملية وإضافتها إلى سجل العمليات."
                        inboxId?.let { database.deleteUnparsedNotification(it) }
                        pendingInboxId = null
                        prefillNote = ""
                        add = false
                        reload()
                    }.onFailure {
                        message = it.message ?: "تعذر حفظ العملية."
                    }
                } else {
                    val operationId = editing!!.id
                    val wasUnderReview = editing!!.status == "يحتاج مراجعة"
                    val changed = database.updateOperation(operationId, d, src, person, amount, currency, ref, note, createdAt)
                    val approved = changed && wasUnderReview && database.updateStatus(operationId, "بانتظار التسليم")
                    message = when {
                        approved -> "تم حفظ البيانات واعتماد العملية؛ ستظهر الآن في سجل العمليات."
                        changed && wasUnderReview -> "تم حفظ البيانات، لكن بقيت نقطة تحتاج مراجعة مثل مرجع مكرر أو فترة مقفلة."
                        changed -> "تم حفظ تعديلات العملية."
                        ref.isNotBlank() && rows.any { it.id != operationId && it.source == src && it.reference == ref } -> "رقم الحوالة موجود مسبقاً لهذا المصدر."
                        else -> "لم يتم التعديل؛ قد تكون الفترة مقفلة أو العملية غير موجودة."
                    }
                    if (changed) { add = false; editing = null; reload() }
                }
            })
        }
    }
}

@Composable
private fun ClosureArchiveCard(daily: List<ClosureRecord>, monthly: List<ClosureRecord>, yearly: List<ClosureRecord>) {
    Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("أرشيف الإقفالات", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("الكشوف المحفوظة تبقى على هذا الهاتف ولا تتغير عند تسجيل عمليات جديدة.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (daily.isEmpty() && monthly.isEmpty() && yearly.isEmpty()) Text("لا توجد كشوف مقفلة حتى الآن.")
            if (daily.isNotEmpty()) {
                Text("الكشوف اليومية (" + daily.size + ")", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                daily.forEach { ClosureRecordCard(it) }
            }
            if (monthly.isNotEmpty()) {
                Text("الكشوف الشهرية (" + monthly.size + ")", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                monthly.forEach { ClosureRecordCard(it) }
            }
            if (yearly.isNotEmpty()) {
                Text("الكشوف السنوية المكتملة (" + yearly.size + ")", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                yearly.forEach { ClosureRecordCard(it) }
            } else {
                Text("يظهر الأرشيف السنوي بعد اكتمال إقفالات الأشهر الاثني عشر.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ClosureRecordCard(record: ClosureRecord) {
    Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(record.periodKey, fontWeight = FontWeight.Bold)
                Text("مقفل", color = Color(0xFF18794E), fontSize = 13.sp)
            }
            listOf("YER" to (record.yerIn to record.yerOut), "SAR" to (record.sarIn to record.sarOut), "USD" to (record.usdIn to record.usdOut)).forEach { (currency, totals) ->
                Text(currency + "  •  وارد: " + money(totals.first) + "  •  صادر: " + money(totals.second), fontSize = 13.sp)
            }
            Text("العمليات: " + record.operationCount + "  •  تم التسليم: " + record.deliveredCount + "  •  بانتظار التسليم: " + record.pendingCount, fontSize = 13.sp)
            if (record.reviewCount > 0 || record.duplicateCount > 0) Text("مراجعة: " + record.reviewCount + "  •  مكرر ملغي: " + record.duplicateCount, fontSize = 13.sp)
            Text("وقت الإقفال: " + SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date(record.closedAt)), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SourceSummaryCard(operations: List<MoneyOperation>, title: String) {
    val grouped = operations.groupBy { it.source }.toSortedMap()
    Card(
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)),
        colors = CardDefaults.cardColors(containerColor = Color.White)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = Color(0xFF142B4D))
            if (grouped.isEmpty()) {
                Text("لا توجد عمليات لهذا القسم حتى الآن.")
            } else {
                grouped.forEach { (source, sourceRows) ->
                    val validRows = sourceRows.filter {
                        it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة"
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(source, fontWeight = FontWeight.SemiBold)
                        Text(
                            "العمليات: ${sourceRows.count { it.status != "مكرر ملغي" }}  •  تحتاج مراجعة: ${sourceRows.count { it.status == "يحتاج مراجعة" }}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        listOf("YER", "SAR", "USD").forEach { code ->
                            val currencyRows = validRows.filter { it.currency == code }
                            Text(
                                "$code  •  ${currencyRows.size} عملية  •  الإجمالي: ${money(currencyRows.sumOf { it.amount })}"
                            )
                        }
                    }
                    if (source != grouped.keys.last()) HorizontalDivider(color = Color(0xFFE5D7B6))
                }
            }
        }
    }
}

private fun reportBounds(record: ClosureRecord): Pair<Long, Long>? {
    val pattern = if (record.periodType == "يومي") "yyyy-MM-dd" else "yyyy-MM"
    val start = runCatching {
        SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(record.periodKey)?.time
    }.getOrNull() ?: return null
    val calendar = java.util.Calendar.getInstance().apply { timeInMillis = start }
    if (record.periodType == "يومي") calendar.add(java.util.Calendar.DAY_OF_MONTH, 1)
    else calendar.add(java.util.Calendar.MONTH, 1)
    return start to calendar.timeInMillis
}

private fun closureReportText(record: ClosureRecord, operations: List<MoneyOperation>, isClosed: Boolean): String {
    val valid = operations.filter { it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
    return buildString {
        append("ملك الكيف\n")
        append("التقرير ").append(record.periodType).append(": ").append(record.periodKey).append("\n")
        append(if (isClosed) "الحالة: مقفل نهائياً\n" else "الحالة: مؤقت وغير مقفل\n")
        if (isClosed) append("وقت الإقفال: ").append(SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(record.closedAt))).append("\n")
        append("\n")
        listOf("YER" to "الريال اليمني", "SAR" to "الريال السعودي", "USD" to "الدولار الأمريكي").forEach { (code, label) ->
            val currencyRows = valid.filter { it.currency == code }
            val incomingRows = currencyRows.filter { it.direction == "وارد" }
            val outgoingRows = currencyRows.filter { it.direction == "صادر" }
            append(label).append(" (").append(code).append(")\n")
            append("الوارد: ").append(money(incomingRows.sumOf { it.amount })).append(" (").append(incomingRows.size).append(" عملية)").append("\n")
            append("الصادر: ").append(money(outgoingRows.sumOf { it.amount })).append(" (").append(outgoingRows.size).append(" عملية)").append("\n")
            append("إجمالي العمليات: ").append(currencyRows.size).append("\n")
        }
        append("\nتم التسليم: ").append(record.deliveredCount)
        append(" • بانتظار التسليم: ").append(record.pendingCount)
        append(" • تحتاج مراجعة: ").append(record.reviewCount)
        append(" • مكرر ملغي: ").append(record.duplicateCount).append("\n\n")
        append("تفاصيل العمليات:\n")
        if (operations.isEmpty()) append("لا توجد تفاصيل عمليات محفوظة لهذه الفترة.\n")
        operations.sortedBy { it.createdAt }.forEach { operation ->
            append(operation.direction).append(" | ").append(operation.source).append(" | ")
                .append(operation.person).append(" | ")
                .append(money(operation.amount)).append(" ").append(operation.currency)
                .append(" | المرجع: ").append(operation.reference.ifBlank { "غير متوفر" })
                .append(" | الحالة: ").append(operation.status)
                .append(" | التاريخ: ").append(SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(operation.createdAt)))
                .append(if (operation.note.isBlank()) "" else " | ملاحظة: " + operation.note)
                .append("\n")
        }
    }
}

@Composable
private fun ReportHistoryCard(
    daily: List<ClosureRecord>,
    monthly: List<ClosureRecord>,
    operations: List<MoneyOperation>
) {
    val context = LocalContext.current
    var searchDate by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf("الكل") }
    var selectedReport by remember { mutableStateOf<Pair<ClosureRecord, Boolean>?>(null) }

    fun previewRecord(periodType: String, periodKey: String): ClosureRecord {
        val pattern = if (periodType == "يومي") "yyyy-MM-dd" else "yyyy-MM"
        val start = SimpleDateFormat(pattern, Locale.US).parse(periodKey)!!.time
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = start }
        if (periodType == "يومي") calendar.add(java.util.Calendar.DAY_OF_MONTH, 1)
        else calendar.add(java.util.Calendar.MONTH, 1)
        val end = calendar.timeInMillis
        val rows = operations.filter { it.createdAt >= start && it.createdAt < end }
        val valid = rows.filter { it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
        fun total(currency: String, direction: String) =
            valid.filter { it.currency == currency && it.direction == direction }.sumOf { it.amount }
        return ClosureRecord(
            periodKey = periodKey,
            periodType = periodType,
            yerIn = total("YER", "وارد"), yerOut = total("YER", "صادر"),
            sarIn = total("SAR", "وارد"), sarOut = total("SAR", "صادر"),
            usdIn = total("USD", "وارد"), usdOut = total("USD", "صادر"),
            operationCount = valid.size,
            deliveredCount = valid.count { it.status == "تم التسليم" },
            pendingCount = valid.count { it.status == "بانتظار التسليم" },
            reviewCount = rows.count { it.status == "يحتاج مراجعة" },
            duplicateCount = rows.count { it.status == "مكرر ملغي" },
            closedAt = 0L
        )
    }

    val closedDailyKeys = daily.map { it.periodKey }.toSet()
    val closedMonthlyKeys = monthly.map { it.periodKey }.toSet()
    val dailyPreviews = operations.map {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(it.createdAt))
    }.distinct().filter { it !in closedDailyKeys }.map { previewRecord("يومي", it) }
    val monthlyPreviews = operations.map {
        SimpleDateFormat("yyyy-MM", Locale.US).format(Date(it.createdAt))
    }.distinct().filter { it !in closedMonthlyKeys }.map { previewRecord("شهري", it) }
    val allReports = (daily.map { it to true } + monthly.map { it to true } +
        dailyPreviews.map { it to false } + monthlyPreviews.map { it to false })
        .filter { (record, _) -> selectedType == "الكل" || record.periodType == selectedType }
        .filter { (record, _) -> searchDate.isBlank() || record.periodKey.contains(searchDate.trim()) }
        .sortedByDescending { it.first.periodKey }

    Card(
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("سجل التقارير", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("يعرض التقارير المؤقتة قبل الإقفال والتقارير النهائية بعد الإقفال.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = searchDate,
                onValueChange = { searchDate = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("بحث بالتاريخ: yyyy-MM-dd أو yyyy-MM") },
                singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("الكل", "يومي", "شهري").forEach { type ->
                    FilterChip(selected = selectedType == type, onClick = { selectedType = type }, label = { Text(type) })
                }
            }
            Text("عدد التقارير: ${allReports.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (allReports.isEmpty()) {
                Text("لا توجد عمليات أو تقارير مطابقة للفترة المحددة.")
            } else {
                allReports.forEach { (report, isClosed) ->
                    Card(
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(report.periodKey, fontWeight = FontWeight.Bold)
                                Text(if (isClosed) "مقفل نهائياً" else "غير مقفل • مؤقت",
                                    color = if (isClosed) Color(0xFF18794E) else Color(0xFF9A6B13))
                            }
                            Text("العمليات: ${report.operationCount} • تم التسليم: ${report.deliveredCount} • بانتظار التسليم: ${report.pendingCount}")
                            TextButton(onClick = { selectedReport = report to isClosed }) { Text("فتح التقرير كاملاً") }
                        }
                    }
                }
            }
        }
    }

    selectedReport?.let { (report, isClosed) ->
        val bounds = reportBounds(report)
        val reportOperations = bounds?.let { (start, end) ->
            operations.filter { it.createdAt >= start && it.createdAt < end }.sortedBy { it.createdAt }
        } ?: emptyList()
        AlertDialog(
            onDismissRequest = { selectedReport = null },
            title = { Text("تقرير ${report.periodType} • ${report.periodKey}") },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(if (isClosed) "حالة التقرير: مقفل نهائياً" else "حالة التقرير: مؤقت وغير مقفل",
                        color = if (isClosed) Color(0xFF18794E) else Color(0xFF9A6B13), fontWeight = FontWeight.Bold)
                    listOf("YER" to "الريال اليمني", "SAR" to "الريال السعودي", "USD" to "الدولار الأمريكي").forEach { (code, label) ->
                        val pair = when (code) {
                            "YER" -> report.yerIn to report.yerOut
                            "SAR" -> report.sarIn to report.sarOut
                            else -> report.usdIn to report.usdOut
                        }
                        val currencyRows = reportOperations.filter { it.currency == code && it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
                        val incomingCount = currencyRows.count { it.direction == "وارد" }
                        val outgoingCount = currencyRows.count { it.direction == "صادر" }
                        Text("$label: وارد ${money(pair.first)} ($incomingCount) • صادر ${money(pair.second)} ($outgoingCount)")
                    }
                    Text("العمليات: ${report.operationCount} • تم التسليم: ${report.deliveredCount} • بانتظار التسليم: ${report.pendingCount}")
                    Text("تحتاج مراجعة: ${report.reviewCount} • مكرر ملغي: ${report.duplicateCount}")
                    HorizontalDivider()
                    Text("تفاصيل العمليات (${reportOperations.size})", fontWeight = FontWeight.Bold)
                    reportOperations.forEach { operation ->
                        Text("${operation.direction} • ${operation.source} • ${operation.person}")
                        Text("${money(operation.amount)} ${operation.currency} • المرجع: ${operation.reference.ifBlank { "غير متوفر" }}")
                        Text("الحالة: ${operation.status} • ${SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(operation.createdAt))}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "تقرير ملك الكيف ${report.periodKey}")
                        putExtra(android.content.Intent.EXTRA_TEXT, closureReportText(report, reportOperations, isClosed))
                    }
                    context.startActivity(android.content.Intent.createChooser(intent, "مشاركة التقرير"))
                }) { Text("مشاركة التقرير") }
            },
            dismissButton = { TextButton(onClick = { selectedReport = null }) { Text("إغلاق") } }
        )
    }
}

@Composable
private fun SummaryCard(operations: List<MoneyOperation>) {
    val active = operations.filter { it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة" }
    Card(
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("إجماليات السجل", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            listOf("YER" to "الريال اليمني", "SAR" to "الريال السعودي", "USD" to "الدولار الأمريكي").forEach { (code, label) ->
                val incoming = active.filter { it.currency == code && it.direction == "وارد" }.sumOf { it.amount }
                val outgoing = active.filter { it.currency == code && it.direction == "صادر" }.sumOf { it.amount }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, fontWeight = FontWeight.Medium)
                    Text("وارد ${money(incoming)}  |  صادر ${money(outgoing)}", fontSize = 13.sp)
                }
            }
            Divider()
            Text("المسلّم: ${operations.count { it.status == "تم التسليم" }}  •  بانتظار التسليم: ${operations.count { it.status == "بانتظار التسليم" }}")
            Text("تحتاج مراجعة: ${operations.count { it.status == "يحتاج مراجعة" }}  •  مكرر ملغي: ${operations.count { it.status == "مكرر ملغي" }}", fontSize = 13.sp)
        }
    }
}

@Composable
private fun PeriodReportCard(operations: List<MoneyOperation>) {
    var selectedSource by remember { mutableStateOf("كل المصادر") }
    val sources = listOf("كل المصادر") + operations.map { it.source }.distinct().sorted()
    val calendar = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val dayStart = calendar.timeInMillis
    val dayEnd = (calendar.clone() as java.util.Calendar).apply {
        add(java.util.Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis
    val monthStart = (calendar.clone() as java.util.Calendar).apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
    }.timeInMillis
    val monthEnd = (calendar.clone() as java.util.Calendar).apply {
        set(java.util.Calendar.DAY_OF_MONTH, 1)
        add(java.util.Calendar.MONTH, 1)
    }.timeInMillis
    Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("التقرير اليومي والشهري", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("تصفية حسب المصدر", fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                sources.chunked(2).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        group.forEach { source ->
                            FilterChip(
                                selected = selectedSource == source,
                                onClick = { selectedSource = source },
                                label = { Text(source, fontSize = 13.sp) }
                            )
                        }
                    }
                }
            }
            listOf(
                Triple("اليوم", dayStart, dayEnd),
                Triple("هذا الشهر", monthStart, monthEnd)
            ).forEach { (period, start, end) ->
                val periodRows = operations.filter {
                    it.createdAt >= start && it.createdAt < end &&
                        (selectedSource == "كل المصادر" || it.source == selectedSource)
                }
                val validRows = periodRows.filter {
                    it.status != "مكرر ملغي" && it.status != "يحتاج مراجعة"
                }
                val reviewCount = periodRows.count { it.status == "يحتاج مراجعة" }
                val duplicateCount = periodRows.count { it.status == "مكرر ملغي" }
                Text(period, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                listOf("YER", "SAR", "USD").forEach { code ->
                    val rows = validRows.filter { it.currency == code }
                    val incoming = rows.filter { it.direction == "وارد" }.sumOf { it.amount }
                    val outgoing = rows.filter { it.direction == "صادر" }.sumOf { it.amount }
                    Text("$code  •  وارد: ${money(incoming)}  •  صادر: ${money(outgoing)}  •  العمليات: ${rows.size}", fontSize = 13.sp)
                }
                Text("تم التسليم: ${validRows.count { it.status == "تم التسليم" }}  •  بانتظار التسليم: ${validRows.count { it.status == "بانتظار التسليم" }}")
                Text("تحتاج مراجعة: $reviewCount  •  مكرر ملغي: $duplicateCount", fontSize = 13.sp)
            }
            Text("التقرير حسب تاريخ تسجيل العملية. لا تدخل عمليات المراجعة أو المكرر الملغي في الإجماليات.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    onAudit: () -> Unit,
    onDelete: () -> Unit,
    canDelete: Boolean,
    showSelection: Boolean = false
) {
    val date = remember(operation.createdAt) {
        SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date(operation.createdAt))
    }
    Card(border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE5D7B6)), shape = MaterialTheme.shapes.large, elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showSelection && operation.status == "بانتظار التسليم") {
                        Checkbox(checked = selected, onCheckedChange = onSelect)
                    }
                    Text(operation.source, fontWeight = FontWeight.Bold)
                }
                Text(operation.status, color = if (operation.status == "تم التسليم") Color(0xFF18794E) else MaterialTheme.colorScheme.primary)
            }
            Text("${operation.direction} • ${operation.person}", fontSize = 15.sp)
            Text("${money(operation.amount)} ${operation.currency}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (operation.reference.isNotBlank()) Text("رقم الحوالة: ${operation.reference}", fontSize = 13.sp)
            if (operation.note.isNotBlank()) Text(operation.note, fontSize = 13.sp)
            Text("تاريخ التسجيل: $date", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            operation.deliveredAt?.let { delivered ->
                val deliveredDate = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault()).format(Date(delivered))
                Text("تاريخ التسليم: $deliveredDate", fontSize = 13.sp, color = Color(0xFF18794E))
            }
            if (operation.status != "مكرر ملغي") {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onEdit) { Text("تعديل") }
                    TextButton(onClick = onAudit) { Text("السجل") }
                    if (operation.status == "بانتظار التسليم") {
                        TextButton(onClick = onDelivered) { Text("تم التسليم") }
                        TextButton(onClick = onReview) { Text("مراجعة") }
                    }
                    if (operation.status == "يحتاج مراجعة") {
                        TextButton(onClick = onReview) { Text("اعتماد البيانات") }
                    }
                    if (operation.status == "بانتظار التسليم" || operation.status == "يحتاج مراجعة") {
                        TextButton(onClick = onDuplicate) { Text("مكرر ملغي") }
                    }
                }
            }
            TextButton(onClick = onDelete, enabled = canDelete) { Text(if (canDelete) "حذف" else "مقفل", color = if (canDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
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
                Text(date, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Divider()
            }
            if (edits.isNotEmpty()) Text("تعديلات البيانات", fontWeight = FontWeight.Bold)
            edits.forEach { edit ->
                val date = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(edit.changedAt))
                Text(edit.fieldName, fontWeight = FontWeight.Medium)
                val oldValue = if (edit.fieldName == "تاريخ العملية") runCatching {
                    SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(edit.oldValue.toLong()))
                }.getOrDefault(edit.oldValue) else edit.oldValue
                val newValue = if (edit.fieldName == "تاريخ العملية") runCatching {
                    SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(edit.newValue.toLong()))
                }.getOrDefault(edit.newValue) else edit.newValue
                Text("$oldValue ← $newValue", fontSize = 13.sp)
                Text(date, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Divider()
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } })
}

@Composable
private fun AddOperationDialog(
    initial: MoneyOperation?,
    defaultDirection: String = "وارد",
    defaultSource: String = "محفظة شلن",
    initialNote: String = "",
    requireReference: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Double, String, String, String, Long) -> Unit
) {
    var direction by remember(initial?.id, defaultDirection) { mutableStateOf(initial?.direction ?: defaultDirection) }
    var source by remember(initial?.id, defaultSource) { mutableStateOf(initial?.source ?: defaultSource) }
    var person by remember(initial?.id) { mutableStateOf(initial?.person ?: "") }
    var amount by remember(initial?.id) { mutableStateOf(initial?.amount?.toString() ?: "") }
    var currency by remember(initial?.id) { mutableStateOf(initial?.currency ?: "YER") }
    var reference by remember(initial?.id) { mutableStateOf(initial?.reference ?: "") }
    var note by remember(initial?.id, initialNote) { mutableStateOf(initial?.note ?: initialNote) }
    var operationDate by remember(initial?.id) {
        mutableStateOf(initial?.createdAt?.let { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(it)) } ?: "")
    }
    var error by remember { mutableStateOf("") }
    val sources = listOf("محفظة شلن", "بنك الشرق اليمني", "بنك الكريمي", "إيزي كاش", "Haseb Payment", "واتساب")
    val currencies = listOf("YER", "SAR", "USD")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "إضافة عملية" else "تعديل العملية") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = direction == "وارد", onClick = { direction = "وارد" }, label = { Text("وارد") })
                    FilterChip(selected = direction == "صادر", onClick = { direction = "صادر" }, label = { Text("صادر") })
                }
                Text("المصدر", fontWeight = FontWeight.Medium)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    sources.chunked(2).forEach { group ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            group.forEach { s ->
                                FilterChip(selected = source == s, onClick = { source = s }, label = { Text(s, fontSize = 13.sp) })
                            }
                        }
                    }
                }
                OutlinedTextField(value = person, onValueChange = { person = it }, label = { Text("اسم المرسل أو المستفيد") }, singleLine = true)
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("المبلغ") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    currencies.forEach { c -> FilterChip(selected = currency == c, onClick = { currency = c }, label = { Text(c) }) }
                }
                OutlinedTextField(value = reference, onValueChange = { reference = it }, label = { Text("رقم الحوالة / المرجع (مطلوب لاعتماد العملية)") }, singleLine = true)
                if (initial != null) OutlinedTextField(value = operationDate, onValueChange = { operationDate = it }, label = { Text("تاريخ العملية (yyyy/MM/dd HH:mm)") }, singleLine = true)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("ملاحظات (اختياري)") }, singleLine = true)
                if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsed = amount.trim().replace(",", "").toDoubleOrNull()
                val parsedDate = if (initial == null) System.currentTimeMillis() else runCatching {
                    val value = operationDate.trim()
                    val formatter = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).apply { isLenient = false }
                    val position = java.text.ParsePosition(0)
                    formatter.parse(value, position)?.takeIf { position.index == value.length }?.time
                }.getOrNull()
                when {
                    person.isBlank() -> error = "أدخل اسم المرسل أو المستفيد."
                    requireReference && reference.isBlank() -> error = "أدخل رقم الحوالة أو المرجع حتى تُعتمد العملية وتظهر في سجل العمليات."
                    parsed == null || parsed <= 0.0 -> error = "أدخل مبلغاً صحيحاً أكبر من صفر."
                    parsedDate == null -> error = "أدخل تاريخاً صحيحاً بالصيغة yyyy/MM/dd HH:mm."
                    else -> onSave(direction, source, person.trim(), parsed, currency, reference.trim(), note.trim(), parsedDate)
                }
            }) { Text("حفظ") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } }
    )
}

private fun money(value: Double): String = String.format(Locale.US, "%,.2f", value)

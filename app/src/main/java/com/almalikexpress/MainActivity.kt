package com.almalikexpress

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AlmalikExpressApp() }
    }
}

@Composable
private fun AlmalikExpressApp() {
    MaterialTheme(colorScheme = lightColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF174A73),
        secondary = androidx.compose.ui.graphics.Color(0xFFC49A35),
        background = androidx.compose.ui.graphics.Color(0xFFF5F7FA)
    )) {
        Scaffold { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Text("الملك إكس برس", fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("سجل العمليات المالية", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item {
                    Card {
                        Column(Modifier.fillMaxWidth().padding(18.dp)) {
                            Text("إجماليات اليوم", fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(12.dp))
                            Text("الريال اليمني: —")
                            Text("الريال السعودي: —")
                            Text("الدولار الأمريكي: —")
                            Text("ستظهر الإجماليات بعد تسجيل العمليات.")
                        }
                    }
                }
                item {
                    Text("مصادر العمليات", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("محفظة شلن", "بنك القطيبي", "بنك الكريمي").forEach { source ->
                            Card {
                                Row(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(source, fontWeight = FontWeight.Medium)
                                    Text("لا توجد عمليات")
                                }
                            }
                        }
                    }
                }
                item {
                    Text(
                        "نسخة تأسيسية: لم يتم تفعيل قراءة الإشعارات أو حفظ العمليات بعد.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

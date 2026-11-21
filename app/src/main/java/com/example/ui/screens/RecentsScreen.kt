package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppLanguage
import com.example.model.CallSummaryRecord
import com.example.model.RiskLevel
import com.example.model.formatDurationMMSS
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPill
import com.example.ui.components.riskColorFor
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentsScreen(
    recents: List<CallSummaryRecord>,
    onCallBack: (String) -> Unit,
    onDeleteRecord: (Long) -> Unit,
    onOpenDemoMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    var selectedRecord by remember { mutableStateOf<CallSummaryRecord?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp)
            .padding(top = 12.dp)
    ) {
        Text(
            text = tr(lang, "الأخيرة", "Recents"),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        Spacer(Modifier.height(14.dp))

        if (recents.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = tr(lang, "لا توجد مكالمات حديثة", "No Recent Calls"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = tr(
                            lang,
                            "تظهر هنا المكالمات المحللة ونتائج الوضع التجريبي",
                            "Analyzed calls and Demo Mode runs appear here"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.subtleText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(18.dp))
                    LiquidGlassPill(
                        onClick = onOpenDemoMode,
                        modifier = Modifier.testTag("recents_empty_demo_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Science,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tr(lang, "تجربة التحليل", "Try Demo"),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(recents, key = { it.id }) { record ->
                    RecentCallCard(
                        record = record,
                        onClick = { selectedRecord = record },
                        onCallBack = { onCallBack(record.phoneNumber) }
                    )
                }
            }
        }
    }

    selectedRecord?.let { rec ->
        ModalBottomSheet(
            onDismissRequest = { selectedRecord = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            CallRecordDetailSheet(
                record = rec,
                onCallBack = {
                    selectedRecord = null
                    onCallBack(rec.phoneNumber)
                },
                onDelete = {
                    onDeleteRecord(rec.id)
                    selectedRecord = null
                }
            )
        }
    }
}

@Composable
private fun RecentCallCard(
    record: CallSummaryRecord,
    onClick: () -> Unit,
    onCallBack: () -> Unit
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    val verdictColor = riskColorFor(record.finalVerdict)
    val dateFmt = remember { SimpleDateFormat("dd MMM • HH:mm", Locale.getDefault()) }

    LiquidGlassCard(
        cornerRadius = 24.dp,
        accentTint = verdictColor,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recent_call_${record.id}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = when (record.finalVerdict) {
                            RiskLevel.DANGER -> Icons.Filled.Error
                            RiskLevel.SUSPICIOUS -> Icons.Filled.Warning
                            else -> Icons.Filled.CheckCircle
                        },
                        contentDescription = null,
                        tint = verdictColor,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = record.contactName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (record.isDemo) {
                                Spacer(Modifier.width(6.dp))
                                LiquidGlassPill(accentTint = glass.listening) {
                                    Text(
                                        text = tr(lang, "تجريبي", "DEMO"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = glass.listening,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${dateFmt.format(Date(record.startedAt))}  •  ${formatDurationMMSS(record.durationSec)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = glass.subtleText
                        )
                    }
                }

                LiquidGlassPill(accentTint = verdictColor) {
                    Text(
                        text = "${verdictLabel(lang, record.finalVerdict)} ${record.finalConfidence}%",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = verdictColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            val topReason = if (lang == AppLanguage.AR) record.reasonsAr.firstOrNull() else record.reasonsEn.firstOrNull()
            if (!topReason.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = topReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (record.highestRiskMoment != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr(
                            lang,
                            "أعلى لحظة خطر: ${formatDurationMMSS(record.highestRiskMoment.timestampSec)}",
                            "Peak risk at ${formatDurationMMSS(record.highestRiskMoment.timestampSec)}"
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = riskColorFor(record.highestRiskMoment.verdict)
                    )
                    if (!record.isDemo && record.phoneNumber.isNotBlank()) {
                        IconButton(onClick = onCallBack, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = Icons.Filled.Call,
                                contentDescription = tr(lang, "معاودة الاتصال", "Call back"),
                                tint = glass.safe,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallRecordDetailSheet(
    record: CallSummaryRecord,
    onCallBack: () -> Unit,
    onDelete: () -> Unit
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    val verdictColor = riskColorFor(record.finalVerdict)
    val reasons = if (lang == AppLanguage.AR) record.reasonsAr else record.reasonsEn

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = record.contactName,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${record.phoneNumber} • ${formatDurationMMSS(record.durationSec)}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = glass.subtleText
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = tr(lang, "حذف السجل", "Delete record"),
                    tint = glass.danger
                )
            }
        }

        // Verdict Summary Card
        LiquidGlassCard(cornerRadius = 22.dp, accentTint = verdictColor, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = verdictLabel(lang, record.finalVerdict),
                        style = MaterialTheme.typography.titleLarge,
                        color = verdictColor
                    )
                    Text(
                        text = "${record.finalConfidence}% ${tr(lang, "(تقدير)", "(est.)")}",
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                        color = verdictColor
                    )
                }
                Text(
                    text = tr(
                        lang,
                        "هذا تقدير ذكي احتمالي وليس مؤكداً بنسبة 100%.",
                        "This is a probabilistic estimate, never 100% certain."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.subtleText
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    record.speakerSimilarity?.let { sim ->
                        StatChip(
                            label = tr(lang, "تطابق الصوت", "Voice Match"),
                            value = "$sim%",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    StatChip(
                        label = tr(lang, "احتمال الاصطناع", "Synthetic Est."),
                        value = "${record.syntheticPercent}%",
                        modifier = Modifier.weight(1f)
                    )
                    StatChip(
                        label = tr(lang, "إشارات احتيال", "Scam Signals"),
                        value = "${record.scamPercent}%",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Highest Risk Moment
        record.highestRiskMoment?.let { peak ->
            val peakColor = riskColorFor(peak.verdict)
            LiquidGlassCard(cornerRadius = 20.dp, accentTint = peakColor, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = tr(
                            lang,
                            "أعلى لحظة خطر • ${formatDurationMMSS(peak.timestampSec)}",
                            "Highest Risk Moment • ${formatDurationMMSS(peak.timestampSec)}"
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        color = peakColor
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (lang == AppLanguage.AR) peak.reasonAr else peak.reasonEn,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Key Reasons
        if (reasons.isNotEmpty()) {
            Text(
                text = tr(lang, "أبرز الأسباب", "Key Reasons"),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            reasons.forEach { r ->
                Text(
                    text = "• $r",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                )
            }
        }

        // Timeline Notes
        if (record.timelineNotes.isNotEmpty()) {
            Text(
                text = tr(lang, "الجدول الزمني للملاحظات", "Timeline of Notes"),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            record.timelineNotes.forEach { note ->
                val noteColor = riskColorFor(note.severity)
                LiquidGlassCard(cornerRadius = 16.dp, accentTint = noteColor, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = note.formattedTimestamp(),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                            color = noteColor
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (lang == AppLanguage.AR) note.textAr else note.textEn,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        if (!record.isDemo && record.phoneNumber.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = onCallBack,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Icon(Icons.Filled.Call, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(tr(lang, "معاودة الاتصال بالرقم", "Call Back Number"))
            }
        }
    }
}

@Composable
private fun StatChip(label: String, value: String, modifier: Modifier = Modifier) {
    val glass = LocalLiquidGlass.current
    LiquidGlassCard(cornerRadius = 14.dp, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = glass.subtleText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

fun verdictLabel(lang: AppLanguage, level: RiskLevel): String = when (level) {
    RiskLevel.LISTENING -> tr(lang, "يستمع...", "Listening...")
    RiskLevel.SAFE -> tr(lang, "آمن", "Safe")
    RiskLevel.SUSPICIOUS -> tr(lang, "مشتبه به", "Suspicious")
    RiskLevel.DANGER -> tr(lang, "خطر", "Danger")
}

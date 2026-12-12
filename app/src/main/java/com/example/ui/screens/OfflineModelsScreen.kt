package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.offline.ArgosRuntimeInspector
import com.example.domain.model.AppLanguage
import com.example.domain.model.DownloadTelemetryFormatter
import com.example.domain.model.ModelDownloadStatus
import com.example.domain.model.OfflineModelPack

@Composable
fun OfflineModelsScreen(
  installedArgosLanguages: Set<AppLanguage>,
  argosPacks: List<OfflineModelPack>,
  isSyncingRegistry: Boolean,
  statusMessage: String?,
  onDownloadLanguageGroup: (AppLanguage) -> Unit,
  onDeleteLanguageGroup: (AppLanguage) -> Unit,
  onSyncRegistry: () -> Unit,
  onDownloadOrResumeArgos: (String) -> Unit,
  onPauseArgos: (String) -> Unit,
  onVerifyArgos: (String) -> Unit,
  onDeleteArgos: (String) -> Unit,
) {
  val downloadedBytes =
    argosPacks
      .filter { it.status == ModelDownloadStatus.INSTALLED || it.status == ModelDownloadStatus.DOWNLOADING || it.status == ModelDownloadStatus.PAUSED }
      .sumOf { it.downloadedBytes }
  val downloadedMb = (downloadedBytes / (1024L * 1024L)).toInt()

  Column(
    modifier =
      Modifier.fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Column {
        Text(
          text = "Argos Language Models",
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = "Download Arabic, English & Indonesian Argos Translate packs (.argosmodel) for LibreTranslate",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      // Storage & Runtime Status Summary
      Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "Argos Model Storage: $downloadedMb MB / 500 MB",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontWeight = FontWeight.Bold,
          )
          LinearProgressIndicator(
            progress = { (downloadedMb / 500f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(8.dp),
          )
          Text(
            text = ArgosRuntimeInspector.runtimeSummary(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
      }

      val activeDownloads =
        argosPacks.filter {
          it.status == ModelDownloadStatus.DOWNLOADING || it.status == ModelDownloadStatus.VERIFYING
        }
      val failedDownloads =
        argosPacks.filter {
          it.status == ModelDownloadStatus.ERROR || it.status == ModelDownloadStatus.CORRUPTED
        }

      if (activeDownloads.isNotEmpty() || failedDownloads.isNotEmpty()) {
        val totalBytes = activeDownloads.sumOf { it.estimatedSizeBytes }.coerceAtLeast(1L)
        val doneBytes = activeDownloads.sumOf { it.downloadedBytes }
        val totalSpeed = activeDownloads.sumOf { it.downloadSpeedBytesPerSec }
        val pct = ((doneBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
        val etaSec =
          if (totalSpeed > 0L) ((totalBytes - doneBytes).coerceAtLeast(0L) / totalSpeed) else null
        val hasFailure = failedDownloads.isNotEmpty() && activeDownloads.isEmpty()

        Surface(
          color =
            if (hasFailure) MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
            else MaterialTheme.colorScheme.secondaryContainer,
          shape = RoundedCornerShape(18.dp),
          modifier = Modifier.fillMaxWidth().testTag("global_download_monitor"),
        ) {
          Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text =
                  if (hasFailure) "Download Failed (${failedDownloads.size} package)"
                  else "Download Working Properly (${activeDownloads.size} active)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color =
                  if (hasFailure) MaterialTheme.colorScheme.error
                  else MaterialTheme.colorScheme.onSecondaryContainer,
              )
              if (!hasFailure) {
                Text(
                  text = "$pct%",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
            if (!hasFailure) {
              LinearProgressIndicator(
                progress = { (doneBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp),
              )
              Text(
                text =
                  "Speed: ${DownloadTelemetryFormatter.formatSpeed(totalSpeed)} • Remaining: ${DownloadTelemetryFormatter.formatEta(etaSec)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
              )
            } else {
              Text(
                text = failedDownloads.firstOrNull()?.errorMessage ?: "Check connection and tap Retry.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
      }

      if (statusMessage != null) {
        Surface(
          color = MaterialTheme.colorScheme.secondaryContainer,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = statusMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
          )
        }
      }

      // Section 1: 1-Tap Language Group Downloads (Arabic, English, Indonesian)
      Text(
        text = "Languages (Arabic • English • Indonesian)",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
      AppLanguage.entries.forEach { language ->
        val relatedPacks =
          when (language) {
            AppLanguage.ARABIC -> argosPacks.filter { it.sourceCode == "ar" || it.targetCode == "ar" }
            AppLanguage.INDONESIAN -> argosPacks.filter { it.sourceCode == "id" || it.targetCode == "id" }
            AppLanguage.ENGLISH -> argosPacks
          }
        val allInstalled = relatedPacks.isNotEmpty() && relatedPacks.all { it.status == ModelDownloadStatus.INSTALLED }
        val anyDownloading = relatedPacks.any { it.status == ModelDownloadStatus.DOWNLOADING || it.status == ModelDownloadStatus.VERIFYING }
        val anyPaused = relatedPacks.any { it.status == ModelDownloadStatus.PAUSED }
        val anyFailed = relatedPacks.any { it.status == ModelDownloadStatus.ERROR || it.status == ModelDownloadStatus.CORRUPTED }
        val combinedTotal = relatedPacks.sumOf { it.estimatedSizeBytes }.coerceAtLeast(1L)
        val combinedDone = relatedPacks.sumOf { it.downloadedBytes }
        val combinedSpeed = relatedPacks.sumOf { it.downloadSpeedBytesPerSec }
        val combinedPercent = ((combinedDone * 100L) / combinedTotal).toInt().coerceIn(0, 100)
        val combinedEta =
          if (combinedSpeed > 0L) ((combinedTotal - combinedDone).coerceAtLeast(0L) / combinedSpeed)
          else null

        ElevatedCard(
          shape = RoundedCornerShape(18.dp),
          colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
          modifier = Modifier.fillMaxWidth().testTag("language_group_card_${language.code}"),
        ) {
          Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "${language.englishName} • ${language.arabicName}",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text =
                    when {
                      allInstalled -> "Ready & Verified (${relatedPacks.size} Argos pairs)"
                      anyDownloading ->
                        "Working: $combinedPercent% • ${DownloadTelemetryFormatter.formatSpeed(combinedSpeed)} • ${DownloadTelemetryFormatter.formatEta(combinedEta)}"
                      anyFailed -> "Failed — tap Retry or check connection"
                      anyPaused -> "Paused at $combinedPercent% — tap Resume"
                      else -> "Includes ${relatedPacks.joinToString(" & ") { "${it.sourceCode.uppercase()}↔${it.targetCode.uppercase()}" }}"
                    },
                  style = MaterialTheme.typography.labelSmall,
                  color =
                    when {
                      anyFailed -> MaterialTheme.colorScheme.error
                      allInstalled -> MaterialTheme.colorScheme.primary
                      else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
              }

              if (allInstalled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Installed",
                    tint = MaterialTheme.colorScheme.primary,
                  )
                  IconButton(
                    onClick = { onDeleteLanguageGroup(language) },
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("delete_lang_${language.code}"),
                  ) {
                    Icon(
                      Icons.Default.Delete,
                      contentDescription = "Delete ${language.englishName} packs",
                      tint = MaterialTheme.colorScheme.error,
                    )
                  }
                }
              } else {
                Button(
                  onClick = { onDownloadLanguageGroup(language) },
                  enabled = !anyDownloading,
                  modifier = Modifier.minimumInteractiveComponentSize().testTag("download_lang_${language.code}"),
                ) {
                  Icon(
                    imageVector =
                      when {
                        anyFailed -> Icons.Default.Refresh
                        anyPaused -> Icons.Default.PlayArrow
                        else -> Icons.Default.Download
                      },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                  )
                  Spacer(Modifier.width(6.dp))
                  Text(
                    when {
                      anyDownloading -> "$combinedPercent%"
                      anyFailed -> "Retry"
                      anyPaused -> "Resume"
                      else -> "Download"
                    }
                  )
                }
              }
            }

            if (anyDownloading) {
              LinearProgressIndicator(
                progress = { (combinedDone.toFloat() / combinedTotal.toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp),
              )
            }
          }
        }
      }

      Spacer(Modifier.height(4.dp))

      // Section 2: Detailed Argos Model Packages with Live Speed / % / ETA / Status
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Argos Package Details",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "argospm-index • Live speed, % & ETA per package",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        OutlinedButton(
          onClick = onSyncRegistry,
          enabled = !isSyncingRegistry,
          modifier = Modifier.testTag("sync_argos_index_button"),
        ) {
          if (isSyncingRegistry) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          } else {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          }
          Spacer(Modifier.width(6.dp))
          Text("Sync Index")
        }
      }

      argosPacks.forEach { pack ->
        ArgosPackDetailCard(
          pack = pack,
          onDownloadOrResume = { onDownloadOrResumeArgos(pack.id) },
          onPause = { onPauseArgos(pack.id) },
          onVerify = { onVerifyArgos(pack.id) },
          onDelete = { onDeleteArgos(pack.id) },
        )
      }

      Spacer(Modifier.height(16.dp))
    }
  }
}

@Composable
private fun ArgosPackDetailCard(
  pack: OfflineModelPack,
  onDownloadOrResume: () -> Unit,
  onPause: () -> Unit,
  onVerify: () -> Unit,
  onDelete: () -> Unit,
) {
  val isFailed = pack.status == ModelDownloadStatus.ERROR || pack.status == ModelDownloadStatus.CORRUPTED

  ElevatedCard(
    shape = RoundedCornerShape(18.dp),
    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier.fillMaxWidth().testTag("argos_pack_${pack.id}"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(pack.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
          Text(
            pack.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        // Health / Failure Badge
        Surface(
          color =
            when {
              isFailed -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
              pack.status == ModelDownloadStatus.INSTALLED || pack.status == ModelDownloadStatus.DOWNLOADING ->
                MaterialTheme.colorScheme.primaryContainer
              else -> MaterialTheme.colorScheme.surfaceVariant
            },
          shape = RoundedCornerShape(999.dp),
          modifier = Modifier.testTag("status_badge_${pack.id}"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (isFailed) {
              Icon(
                Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(14.dp),
              )
            } else if (pack.status == ModelDownloadStatus.INSTALLED) {
              Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(14.dp),
              )
            }
            Text(
              text = pack.healthStatusLabel,
              style = MaterialTheme.typography.labelSmall,
              color =
                when {
                  isFailed -> MaterialTheme.colorScheme.error
                  pack.status == ModelDownloadStatus.INSTALLED || pack.status == ModelDownloadStatus.DOWNLOADING ->
                    MaterialTheme.colorScheme.onPrimaryContainer
                  else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
          }
        }
      }

      // Live Progress Bar + Speed + Percentage + Remaining Time
      if (pack.status == ModelDownloadStatus.DOWNLOADING || pack.status == ModelDownloadStatus.PAUSED || pack.status == ModelDownloadStatus.VERIFYING) {
        LinearProgressIndicator(
          progress = { pack.progressFraction },
          modifier = Modifier.fillMaxWidth().height(7.dp).testTag("progress_bar_${pack.id}"),
        )
        Surface(
          color = MaterialTheme.colorScheme.surfaceVariant,
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "${pack.progressPercent}% (${DownloadTelemetryFormatter.formatBytes(pack.downloadedBytes)} / ${DownloadTelemetryFormatter.formatBytes(pack.estimatedSizeBytes)})",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.testTag("telemetry_percent_${pack.id}"),
            )
            Text(
              text =
                if (pack.status == ModelDownloadStatus.DOWNLOADING)
                  "${DownloadTelemetryFormatter.formatSpeed(pack.downloadSpeedBytesPerSec)} • ${DownloadTelemetryFormatter.formatEta(pack.etaSeconds)}"
                else pack.status.name,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.testTag("telemetry_speed_eta_${pack.id}"),
            )
          }
        }
      } else {
        Text(
          text =
            "${DownloadTelemetryFormatter.formatBytes(pack.downloadedBytes)} / ${DownloadTelemetryFormatter.formatBytes(pack.estimatedSizeBytes)} • ${pack.compatibilityNote}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (!pack.sha256Actual.isNullOrBlank()) {
        Text(
          text = "SHA-256: ${pack.sha256Actual.take(24)}…",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (!pack.errorMessage.isNullOrBlank()) {
        Surface(
          color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
            Text(
              text = pack.errorMessage,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
        }
      }

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (pack.status) {
          ModelDownloadStatus.DOWNLOADING -> {
            OutlinedButton(onClick = onPause, modifier = Modifier.testTag("pause_${pack.id}")) {
              Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Pause")
            }
          }
          ModelDownloadStatus.PAUSED -> {
            Button(onClick = onDownloadOrResume, modifier = Modifier.testTag("resume_${pack.id}")) {
              Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Resume")
            }
            OutlinedButton(onClick = onDelete) { Text("Cancel") }
          }
          ModelDownloadStatus.INSTALLED -> {
            FilledTonalButton(onClick = onVerify, modifier = Modifier.testTag("verify_${pack.id}")) {
              Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Verify Package")
            }
            OutlinedButton(onClick = onDelete, modifier = Modifier.testTag("delete_${pack.id}")) {
              Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Delete")
            }
          }
          ModelDownloadStatus.ERROR,
          ModelDownloadStatus.CORRUPTED -> {
            Button(
              onClick = onDownloadOrResume,
              colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
              modifier = Modifier.testTag("retry_${pack.id}"),
            ) {
              Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Retry Download")
            }
            OutlinedButton(onClick = onDelete) { Text("Clear") }
          }
          ModelDownloadStatus.VERIFYING -> {
            OutlinedButton(onClick = {}, enabled = false) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(6.dp))
              Text("Verifying…")
            }
          }
          else -> {
            Button(onClick = onDownloadOrResume, modifier = Modifier.testTag("download_${pack.id}")) {
              Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Download")
            }
          }
        }
      }
    }
  }
}

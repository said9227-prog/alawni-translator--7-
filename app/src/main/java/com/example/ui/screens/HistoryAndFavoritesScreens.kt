package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.local.TranslationHistoryEntity
import com.example.domain.model.AppLanguage
import com.example.service.WhatsAppShareHelper
import java.text.DateFormat
import java.util.Date

@Composable
fun HistoryScreen(
  items: List<TranslationHistoryEntity>,
  searchQuery: String,
  onSearchQueryChanged: (String) -> Unit,
  onToggleFavorite: (Long, Boolean) -> Unit,
  onDeleteEntry: (Long) -> Unit,
  onClearAll: () -> Unit,
  onOpenInTranslator: (TranslationHistoryEntity) -> Unit,
  onShowSnackbar: (String) -> Unit,
) {
  var showClearDialog by remember { mutableStateOf(false) }

  if (showClearDialog) {
    AlertDialog(
      onDismissRequest = { showClearDialog = false },
      title = { Text("Clear all history?") },
      text = { Text("All saved local SQLite translation history and favorites will be permanently deleted.") },
      confirmButton = {
        TextButton(
          onClick = {
            onClearAll()
            showClearDialog = false
          }
        ) {
          Text("Clear All", color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
      },
    )
  }

  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column {
          Text(
            text = "Translation History",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
          )
          Text(
            text = "Stored locally in SQLite (${items.size} entries)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (items.isNotEmpty()) {
          OutlinedButton(
            onClick = { showClearDialog = true },
            modifier = Modifier.testTag("clear_history_button"),
          ) {
            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Clear")
          }
        }
      }

      OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChanged,
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        placeholder = { Text("Search Arabic, English, or Indonesian history...") },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("history_search_input"),
      )

      if (items.isEmpty()) {
        EmptyStateCard(
          icon = Icons.Default.History,
          title = if (searchQuery.isBlank()) "No translations yet" else "No matching translations",
          subtitle =
            if (searchQuery.isBlank())
              "Your offline and online translations will appear privately on this device."
            else "Try a different keyword or language code.",
        )
      } else {
        LazyColumn(
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          items(items, key = { it.id }) { entry ->
            HistoryEntryCard(
              entry = entry,
              onToggleFavorite = { onToggleFavorite(entry.id, entry.isFavorite) },
              onDelete = { onDeleteEntry(entry.id) },
              onClick = { onOpenInTranslator(entry) },
              onShowSnackbar = onShowSnackbar,
            )
          }
        }
      }
    }
  }
}

@Composable
fun FavoritesScreen(
  favorites: List<TranslationHistoryEntity>,
  onToggleFavorite: (Long, Boolean) -> Unit,
  onDeleteEntry: (Long) -> Unit,
  onOpenInTranslator: (TranslationHistoryEntity) -> Unit,
  onShowSnackbar: (String) -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(
      modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Column {
        Text(
          text = "Favorites",
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Bold,
        )
        Text(
          text = "${favorites.size} starred translations",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      if (favorites.isEmpty()) {
        EmptyStateCard(
          icon = Icons.Default.FavoriteBorder,
          title = "No favorite translations yet",
          subtitle = "Tap the heart icon on any translated message to keep it handy offline.",
        )
      } else {
        LazyColumn(
          contentPadding = PaddingValues(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          items(favorites, key = { it.id }) { entry ->
            HistoryEntryCard(
              entry = entry,
              onToggleFavorite = { onToggleFavorite(entry.id, entry.isFavorite) },
              onDelete = { onDeleteEntry(entry.id) },
              onClick = { onOpenInTranslator(entry) },
              onShowSnackbar = onShowSnackbar,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun HistoryEntryCard(
  entry: TranslationHistoryEntity,
  onToggleFavorite: () -> Unit,
  onDelete: () -> Unit,
  onClick: () -> Unit,
  onShowSnackbar: (String) -> Unit,
) {
  val context = LocalContext.current
  val srcLang = AppLanguage.fromCode(entry.sourceLanguageCode)
  val tgtLang = AppLanguage.fromCode(entry.targetLanguageCode)
  val dateLabel = remember(entry.createdAtEpochMs) {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
      .format(Date(entry.createdAtEpochMs))
  }

  ElevatedCard(
    onClick = onClick,
    shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier.fillMaxWidth().testTag("history_card_${entry.id}"),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          color = MaterialTheme.colorScheme.primaryContainer,
          shape = RoundedCornerShape(999.dp),
        ) {
          Text(
            text = "${entry.sourceLanguageCode.uppercase()} → ${entry.targetLanguageCode.uppercase()} • ${entry.modeUsed}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
          )
        }
        Text(
          text = dateLabel,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      CompositionLocalProvider(
        LocalLayoutDirection provides
          if (srcLang?.isRtl == true) LayoutDirection.Rtl else LayoutDirection.Ltr
      ) {
        Text(
          text = entry.sourceText,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.fillMaxWidth(),
        )
      }

      CompositionLocalProvider(
        LocalLayoutDirection provides
          if (tgtLang?.isRtl == true) LayoutDirection.Rtl else LayoutDirection.Ltr
      ) {
        Text(
          text = entry.translatedText,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.fillMaxWidth(),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = entry.engineLabel,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Row {
          IconButton(
            onClick = {
              WhatsAppShareHelper.copyToClipboard(context, "Alawni Translation", entry.translatedText)
              onShowSnackbar("Copied translation")
            },
            modifier = Modifier.minimumInteractiveComponentSize(),
          ) {
            Icon(Icons.Default.ContentCopy, contentDescription = "Copy translation")
          }
          IconButton(
            onClick = onToggleFavorite,
            modifier = Modifier.minimumInteractiveComponentSize(),
          ) {
            Icon(
              imageVector = if (entry.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
              contentDescription = "Toggle favorite",
              tint =
                if (entry.isFavorite) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(
            onClick = onDelete,
            modifier = Modifier.minimumInteractiveComponentSize(),
          ) {
            Icon(
              Icons.Default.Delete,
              contentDescription = "Delete entry",
              tint = MaterialTheme.colorScheme.error,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun EmptyStateCard(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  subtitle: String,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    shape = RoundedCornerShape(22.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(44.dp),
      )
      Spacer(Modifier.height(4.dp))
      Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      Text(
        subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

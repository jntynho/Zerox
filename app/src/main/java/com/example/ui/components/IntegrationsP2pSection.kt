package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.downloads.DownloadStorage
import com.example.network.p2p.P2pConfig
import com.example.network.p2p.P2pSettings
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Clean flat-matte P2P Torrent Streaming settings card inside Integrations.
 * Reuses the exact GroupedCard, SettingsRow, AppSwitch, SettingsValueChevron,
 * UnifiedAnimatedDropdownMenu, and SettingsExpandableVisibility components.
 */
@Composable
fun IntegrationsP2pSection(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settingsColors = rememberSettingsColors()
    val accentColor = LocalAccentColor.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        P2pSettings.hydrate(context)
    }

    val p2pConfig by P2pSettings.config.collectAsStateWithLifecycle()
    var cacheLimitExpanded by remember { mutableStateOf(false) }
    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    var isClearingCache by remember { mutableStateOf(false) }

    LaunchedEffect(p2pConfig.enabled, p2pConfig.cacheLimitMb, p2pConfig.autoFallbackActive) {
        cacheSizeBytes = withContext(Dispatchers.IO) {
            P2pSettings.getCacheSizeBytes(context)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionHeader(
            text = stringResource(id = R.string.settings_integrations_p2p_section)
        )

        GroupedCard(colors = settingsColors) {
            SettingsRow(
                title = stringResource(id = R.string.settings_integrations_p2p_enable_title),
                subtitle = stringResource(id = R.string.settings_integrations_p2p_enable_subtitle),
                trailing = {
                    AppSwitch(
                        checked = p2pConfig.enabled,
                        onCheckedChange = { next ->
                            P2pSettings.setEnabled(context, next)
                        },
                        modifier = Modifier.testTag("settings_p2p_enable_switch")
                    )
                },
                onClick = {
                    P2pSettings.setEnabled(context, !p2pConfig.enabled)
                },
                modifier = Modifier.testTag("settings_p2p_enable_row")
            )

            SettingsDivider(colors = settingsColors)

            SettingsRow(
                title = stringResource(id = R.string.settings_integrations_p2p_auto_fallback_title),
                subtitle = stringResource(id = R.string.settings_integrations_p2p_auto_fallback_subtitle),
                trailing = {
                    AppSwitch(
                        checked = p2pConfig.autoFallbackOnDebridExpired,
                        onCheckedChange = { next ->
                            P2pSettings.setAutoFallbackOnDebridExpired(context, next)
                        },
                        modifier = Modifier.testTag("settings_p2p_auto_fallback_switch")
                    )
                },
                onClick = {
                    P2pSettings.setAutoFallbackOnDebridExpired(context, !p2pConfig.autoFallbackOnDebridExpired)
                },
                modifier = Modifier.testTag("settings_p2p_auto_fallback_row")
            )

            SettingsExpandableVisibility(visible = p2pConfig.enabled || p2pConfig.autoFallbackOnDebridExpired) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsDivider(colors = settingsColors)

                    SettingsRow(
                        title = stringResource(id = R.string.settings_integrations_p2p_show_seeders_title),
                        trailing = {
                            AppSwitch(
                                checked = p2pConfig.showSeedersOverlay,
                                onCheckedChange = { next ->
                                    P2pSettings.setShowSeedersOverlay(context, next)
                                },
                                modifier = Modifier.testTag("settings_p2p_show_seeders_switch")
                            )
                        },
                        onClick = {
                            P2pSettings.setShowSeedersOverlay(context, !p2pConfig.showSeedersOverlay)
                        },
                        modifier = Modifier.testTag("settings_p2p_show_seeders_row")
                    )

                    SettingsDivider(colors = settingsColors)

                    Box(modifier = Modifier.fillMaxWidth()) {
                        SettingsRow(
                            title = stringResource(id = R.string.settings_integrations_p2p_cache_limit_title),
                            trailing = {
                                SettingsValueChevron(
                                    value = P2pSettings.formatCacheLimitLabel(p2pConfig.cacheLimitMb),
                                    colors = settingsColors
                                )
                            },
                            onClick = { cacheLimitExpanded = true },
                            modifier = Modifier.testTag("settings_p2p_cache_limit_row")
                        )

                        UnifiedAnimatedDropdownMenu(
                            expanded = cacheLimitExpanded,
                            onDismissRequest = { cacheLimitExpanded = false },
                            containerColor = settingsColors.cardContainer,
                            modifier = Modifier.widthIn(min = 148.dp)
                        ) {
                            P2pConfig.CACHE_LIMIT_OPTIONS_MB.forEach { limitMb ->
                                val selected = limitMb == p2pConfig.cacheLimitMb
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = P2pSettings.formatCacheLimitLabel(limitMb),
                                            color = if (selected) accentColor else settingsColors.textPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                        )
                                    },
                                    trailingIcon = if (selected) {
                                        {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.CHECK),
                                                contentDescription = null,
                                                tint = accentColor
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        cacheLimitExpanded = false
                                        P2pSettings.setCacheLimitMb(context, limitMb)
                                    }
                                )
                            }
                        }
                    }

                    SettingsDivider(colors = settingsColors)

                    val cacheSizeLabel = remember(cacheSizeBytes, isClearingCache) {
                        if (isClearingCache) {
                            "Clearing..."
                        } else if (cacheSizeBytes <= 0L) {
                            "Empty"
                        } else {
                            DownloadStorage.formatBytes(cacheSizeBytes)
                        }
                    }
                    SettingsRow(
                        title = stringResource(id = R.string.settings_integrations_p2p_clear_cache_title),
                        trailing = {
                            Text(
                                text = cacheSizeLabel,
                                color = if (cacheSizeBytes > 0L) accentColor else settingsColors.textSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(end = 2.dp)
                            )
                        },
                        onClick = if (cacheSizeBytes > 0L && !isClearingCache) {
                            {
                                isClearingCache = true
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        P2pSettings.clearCache(context)
                                    }
                                    cacheSizeBytes = 0L
                                    isClearingCache = false
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.settings_integrations_p2p_cache_cleared),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.testTag("settings_p2p_clear_cache_row")
                    )
                }
            }
        }

        SettingsFooterCaption(
            text = stringResource(id = R.string.settings_integrations_p2p_footer)
        )
    }
}

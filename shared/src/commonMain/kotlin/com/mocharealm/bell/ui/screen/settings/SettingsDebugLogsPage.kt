// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mocharealm.bell.domain.repository.AppDebugLog
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_clear_logs
import com.mocharealm.bell.resources.settings_debug_logs
import com.mocharealm.bell.resources.settings_debug_logs_empty
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.MusicPage
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DebugLogsSettings(groupColor: Color, dark: Boolean) {
    val logLines by AppDebugLog.lines.collectAsState()
    val logsText = logLines.asReversed().joinToString("\n")
    val foreground = if (dark) Color.White else Color.Black
    val secondary = if (dark) Color(0xFF98989D) else Color(0xFF8E8E93)

    MusicPage(
        stringResource(Res.string.settings_debug_logs),
        largeTitle = false,
        horizontalInset = 20.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = "settings-debug-logs-body") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    CopyDebugLogsAction(logsText)
                    SettingsListRow(
                        title = stringResource(Res.string.settings_clear_logs),
                        enabled = logLines.isNotEmpty(),
                        showTopSeparator = true,
                        showDisclosure = false,
                        titleColor = Color(0xFFFF3B30),
                        onClick = { AppDebugLog.clear() },
                    )
                }
                SettingsGroup(groupColor) {
                    Box(Modifier.fillMaxWidth().padding(16.dp)) {
                        if (logLines.isEmpty()) {
                            MusicText(
                                stringResource(Res.string.settings_debug_logs_empty),
                                15,
                                secondary,
                                lines = 4,
                            )
                        } else {
                            SelectionContainer {
                                Text(
                                    text = logsText,
                                    color = foreground,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_debug_logs
import com.mocharealm.bell.resources.settings_feedback
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun FeedbackSettings(
    reporter: DiagnosticReporter,
    groupColor: Color,
    navigate: (String) -> Unit,
) {
    MusicPage(
        stringResource(Res.string.settings_feedback),
        largeTitle = false,
        horizontalInset = 20.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = "settings-feedback-diagnostics") {
            SettingsGroup(groupColor) {
                DiagnosticExportAction(reporter)
                SettingsListRow(
                    title = stringResource(Res.string.settings_debug_logs),
                    showTopSeparator = true,
                    showDisclosure = true,
                    onClick = { navigate(Routes.SettingsDebugLogs) },
                )
            }
        }
    }
}

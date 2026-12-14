// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.login

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.resources.connect_library
import com.mocharealm.bell.resources.connecting
import com.mocharealm.bell.resources.continue_as_guest
import com.mocharealm.bell.resources.continue_as_guest_subtitle
import com.mocharealm.bell.resources.cookie_header_hint
import com.mocharealm.bell.resources.login_subtitle
import com.mocharealm.bell.resources.password
import com.mocharealm.bell.resources.remove_saved_account
import com.mocharealm.bell.resources.saved_accounts
import com.mocharealm.bell.resources.server_address
import com.mocharealm.bell.resources.settings_server
import com.mocharealm.bell.resources.sign_in_with_cookie
import com.mocharealm.bell.resources.sign_in_with_cookie_subtitle
import com.mocharealm.bell.resources.sign_in_with_google
import com.mocharealm.bell.resources.signing_in
import com.mocharealm.bell.resources.use_another_google_account
import com.mocharealm.bell.resources.use_another_google_account_subtitle
import com.mocharealm.bell.resources.username
import com.mocharealm.bell.resources.youtube_login_subtitle
import com.mocharealm.bell.ui.composables.BellButton
import com.mocharealm.bell.ui.composables.BellField
import com.mocharealm.bell.ui.composables.BellFormSurface
import com.mocharealm.bell.ui.composables.BellGroup
import com.mocharealm.bell.ui.composables.BellRow
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.referenceTopInset
import com.mocharealm.bell.ui.utils.displayText
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LoginScreen(viewModel: LoginViewModel) {
    if (viewModel.isYouTubeAuth) {
        YouTubeLoginScreen(viewModel)
    } else {
        ClassicServerLoginScreen(viewModel)
    }
}

@Composable
private fun YouTubeLoginScreen(viewModel: LoginViewModel) {
    val textAppName = stringResource(Res.string.app_name)
    val textSubtitle = stringResource(Res.string.youtube_login_subtitle)
    val textSignInGoogle = stringResource(Res.string.sign_in_with_google)
    val textSigningIn = stringResource(Res.string.signing_in)
    val textContinueGuest = stringResource(Res.string.continue_as_guest)
    val textContinueGuestSub = stringResource(Res.string.continue_as_guest_subtitle)
    val textUseCookie = stringResource(Res.string.sign_in_with_cookie)
    val textUseCookieSub = stringResource(Res.string.sign_in_with_cookie_subtitle)
    val textCookieHint = stringResource(Res.string.cookie_header_hint)
    val textSavedAccounts = stringResource(Res.string.saved_accounts)
    val textAnotherAccount = stringResource(Res.string.use_another_google_account)
    val textAnotherAccountSub = stringResource(Res.string.use_another_google_account_subtitle)
    val textRemoveAccount = stringResource(Res.string.remove_saved_account)

    val observedState by viewModel.state.collectAsState()
    val errorText = observedState.error?.displayText()
    val form by viewModel.form.collectAsState()
    val savedAccounts by viewModel.inactive.collectAsState()
    var showCookieEntry by remember { mutableStateOf(false) }

    BellFormSurface {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(horizontal = 20.dp, vertical = referenceTopInset() + 14.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item { MusicText(textAppName, 34, weight = FontWeight.Bold) }
            item { MusicText(textSubtitle, 18, color = Color(0xFF8E8E93), lines = 3) }
            errorText?.let { item { MusicText(it, 15, MusicAccent, lines = 4) } }
            if (savedAccounts.isNotEmpty()) {
                item { MusicText(textSavedAccounts, 20, weight = FontWeight.SemiBold) }
                item {
                    BellGroup {
                        savedAccounts.forEachIndexed { index, account ->
                            BellRow(
                                title =
                                    account.user.name.ifBlank {
                                        account.serverName.ifBlank { account.server }
                                    },
                                subtitle = account.serverName.ifBlank { account.server },
                                onClick = { viewModel.resumeSavedServer(account) },
                                trailing = {
                                    MusicText(
                                        textRemoveAccount,
                                        14,
                                        MusicAccent,
                                        modifier =
                                            Modifier.clickable(enabled = !observedState.loading) {
                                                viewModel.removeSavedServer(account)
                                            }.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                },
                                showTopSeparator = index > 0,
                                enabled = !observedState.loading,
                            )
                        }
                    }
                }
            }
            item {
                BellButton(
                    if (observedState.loading) textSigningIn else textSignInGoogle,
                    { viewModel.accept(LoginIntent.SignInWithYouTube) },
                    Modifier.fillMaxWidth(),
                    !observedState.loading,
                )
            }
            item {
                BellGroup {
                    BellRow(
                        title = textContinueGuest,
                        subtitle = textContinueGuestSub,
                        onClick = { viewModel.accept(LoginIntent.ContinueAsGuest) },
                        showTopSeparator = false,
                        enabled = !observedState.loading,
                    )
                    BellRow(
                        title = textAnotherAccount,
                        subtitle = textAnotherAccountSub,
                        onClick = { viewModel.accept(LoginIntent.SignInFreshWithYouTube) },
                        showTopSeparator = true,
                        enabled = !observedState.loading,
                    )
                    BellRow(
                        title = textUseCookie,
                        subtitle = textUseCookieSub,
                        onClick = { showCookieEntry = !showCookieEntry },
                        showTopSeparator = true,
                        enabled = !observedState.loading,
                    )
                }
            }
            if (showCookieEntry) {
                item {
                    BellGroup {
                        BellField(
                            form.password,
                            { viewModel.accept(LoginIntent.PasswordChanged(it)) },
                            textCookieHint,
                            secret = true,
                        )
                    }
                }
                item {
                    BellButton(
                        if (observedState.loading) textSigningIn else textUseCookie,
                        {
                            viewModel.accept(
                                LoginIntent.Login(
                                    "https://music.youtube.com",
                                    "",
                                    form.password,
                                )
                            )
                            viewModel.accept(LoginIntent.PasswordChanged(""))
                        },
                        Modifier.fillMaxWidth(),
                        !observedState.loading && form.password.isNotBlank(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ClassicServerLoginScreen(viewModel: LoginViewModel) {
    val textAppName = stringResource(Res.string.app_name)
    val textConnectLibrary = stringResource(Res.string.connect_library)
    val textConnecting = stringResource(Res.string.connecting)
    val textLoginSubtitle = stringResource(Res.string.login_subtitle)
    val textPassword = stringResource(Res.string.password)
    val textServerAddress = stringResource(Res.string.server_address)
    val textUsername = stringResource(Res.string.username)

    val observedState by viewModel.state.collectAsState()
    val errorText = observedState.error?.displayText()

    val form by viewModel.form.collectAsState()
    val savedServers by viewModel.inactive.collectAsState()
    val server = form.server
    val user = form.user
    val password = form.password
    BellFormSurface {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(horizontal = 20.dp, vertical = referenceTopInset() + 14.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item { MusicText(textAppName, 34, weight = FontWeight.Bold) }
            item { MusicText(textLoginSubtitle, 20, color = Color(0xFF737373)) }
            item {
                BellGroup {
                    BellField(
                        server,
                        { viewModel.accept(LoginIntent.ServerChanged(it)) },
                        textServerAddress,
                    )
                    BellField(
                        user,
                        { viewModel.accept(LoginIntent.UserChanged(it)) },
                        textUsername,
                    )
                    BellField(
                        password,
                        { viewModel.accept(LoginIntent.PasswordChanged(it)) },
                        textPassword,
                        true,
                    )
                }
            }
            errorText?.let { item { MusicText(it, 15, MusicAccent, lines = 3) } }
            item {
                BellButton(
                    if (observedState.loading) textConnecting else textConnectLibrary,
                    { viewModel.accept(LoginIntent.Submit) },
                    Modifier.fillMaxWidth(),
                    !observedState.loading && user.isNotBlank() && server.isNotBlank(),
                )
            }
            if (savedServers.isNotEmpty()) {
                item { MusicText(stringResource(Res.string.settings_server), 20) }
                items(savedServers.size) { index ->
                    val saved = savedServers[index]
                    BellButton(
                        saved.serverName.ifBlank { saved.server },
                        { viewModel.resumeSavedServer(saved) },
                        Modifier.fillMaxWidth(),
                        enabled = !observedState.loading,
                    )
                }
            }
        }
    }
}

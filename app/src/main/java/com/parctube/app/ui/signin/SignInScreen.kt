package com.parctube.app.ui.signin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.parctube.app.ui.components.RequestInitialFocus
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.data.SignInState
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.ui.theme.Parc
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
fun SignInScreen(onSignedIn: () -> Unit) {
    val repo = YouTubeRepository
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<SignInState>(SignInState.Unknown) }
    val button = remember { FocusRequester() }
    RequestInitialFocus(button, state is SignInState.SignedIn || state is SignInState.SignedOut || state is SignInState.Failed)

    LaunchedEffect(Unit) {
        state = runCatching { repo.signInState() }
            .getOrElse { SignInState.Failed(it.message ?: it.javaClass.simpleName) }
    }

    fun startSignIn() {
        scope.launch {
            repo.signIn()
                .catch { e -> state = SignInState.Failed(e.message ?: e.javaClass.simpleName) }
                .collect {
                    state = it
                    if (it is SignInState.SignedIn) {
                        repo.notifyAccountChanged()
                        onSignedIn()
                    }
                }
        }
    }

    Box(Modifier.fillMaxSize().background(Parc.Background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            when (val s = state) {
                SignInState.Unknown -> Text("Checking account…")
                is SignInState.SignedIn -> {
                    Text("Signed in", style = MaterialTheme.typography.headlineSmall)
                    Text(s.name ?: "YouTube account", color = Parc.TextSoft)
                    Button(onClick = ::startSignIn, modifier = Modifier.focusRequester(button)) { Text("Add another account") }
                }
                SignInState.SignedOut, is SignInState.Failed -> {
                    Text("Sign in to YouTube", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "You'll get a code to enter on your phone or computer.",
                        color = Parc.TextSoft,
                    )
                    if (s is SignInState.Failed) Text(s.message, color = Parc.Accent)
                    Button(onClick = ::startSignIn, modifier = Modifier.focusRequester(button)) { Text("Get sign-in code") }
                }
                is SignInState.AwaitingCode -> {
                    Text("On your phone or computer, go to", color = Parc.TextSoft)
                    Text(s.url, style = MaterialTheme.typography.headlineSmall)
                    Text("and enter this code", color = Parc.TextSoft)
                    Text(
                        s.code,
                        fontSize = 56.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 6.sp,
                        modifier = Modifier
                            .background(Parc.Surface, RoundedCornerShape(16.dp))
                            .padding(horizontal = 36.dp, vertical = 16.dp),
                    )
                    Text("This screen updates by itself once you approve.", color = Parc.TextMuted)
                }
            }
        }
    }
}

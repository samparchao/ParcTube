package com.parctube.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.Text
import com.parctube.app.ui.CrashReportScreen
import com.parctube.app.ui.deviceinfo.DeviceInfoScreen
import com.parctube.app.ui.home.HomeScreen
import com.parctube.app.ui.home.SubscriptionsScreen
import com.parctube.app.ui.signin.SignInScreen
import com.parctube.app.ui.theme.Parc
import com.parctube.app.ui.theme.ParcTheme

enum class Destination(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Subscriptions("Subscriptions", Icons.Filled.List),
    Account("Account", Icons.Filled.AccountCircle),
    DeviceInfo("Device info", Icons.Filled.Info),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ParcTheme { App() } }
    }
}

@Composable
private fun App() {
    var destination by rememberSaveable { mutableStateOf(Destination.Home) }
    val context = LocalContext.current
    var crash by remember { mutableStateOf(CrashReporter.lastCrash(context)) }
    crash?.let { report ->
        CrashReportScreen(report, onDismiss = { CrashReporter.clear(context); crash = null })
        return
    }
    val onPlay: (com.parctube.app.data.Video) -> Unit = {
        Toast.makeText(context, "Player arrives in milestone 3", Toast.LENGTH_SHORT).show()
    }

    // Home A layout: collapsed icon rail that expands into a labelled sidebar on focus,
    // dimming the content behind it.
    ModalNavigationDrawer(
        scrimBrush = Brush.horizontalGradient(listOf(Color(0xE6050608), Color(0x99050608))),
        drawerContent = { drawerValue ->
            Column(
                Modifier
                    .fillMaxHeight()
                    .background(Parc.Background)
                    .padding(horizontal = 12.dp, vertical = 28.dp)
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    if (drawerValue == DrawerValue.Open) "ParcTube" else "P",
                    style = MaterialTheme.typography.titleMedium,
                    color = Parc.Accent,
                    modifier = Modifier.padding(start = 14.dp, bottom = 18.dp),
                )
                Destination.entries.forEach { dest ->
                    NavigationDrawerItem(
                        selected = destination == dest,
                        onClick = { destination = dest },
                        leadingContent = { Icon(dest.icon, contentDescription = null, modifier = Modifier.size(22.dp)) },
                    ) { Text(dest.label) }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize().padding(start = 72.dp)) {
            when (destination) {
                Destination.Home -> HomeScreen(onPlay = onPlay)
                Destination.Subscriptions -> SubscriptionsScreen(onPlay = onPlay)
                Destination.Account -> SignInScreen(onSignedIn = { destination = Destination.Home })
                Destination.DeviceInfo -> DeviceInfoScreen()
            }
        }
    }
}

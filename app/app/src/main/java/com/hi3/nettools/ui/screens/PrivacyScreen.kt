package com.hi3.nettools.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// One section of the policy: a heading and a plain-language paragraph.
private data class PrivacySection(val title: String, val body: String)

private val SECTIONS = listOf(
    PrivacySection(
        "Runs on your device",
        "Hi3-NetTools runs on the phone in your pocket. It has no account, no sign-in, " +
            "no analytics, and no usage tracking. Nobody operates a server that watches " +
            "what you do with it.",
    ),
    PrivacySection(
        "What it stores, and where",
        "In standalone mode the app keeps only what you create, and all of it stays on the " +
            "device: your settings, saved SSH and serial sessions, parameter presets, " +
            "favorites, and run history. You can clear the run history from the History tab " +
            "and remove saved sessions from each tool. Uninstalling the app removes the rest.",
    ),
    PrivacySection(
        "Where traffic goes",
        "A scan, lookup, or capture reaches out only when you run it, and only to the host or " +
            "network you entered. The app does not phone home and does not send your targets " +
            "or results anywhere on its own.",
    ),
    PrivacySection(
        "Tools that use public services",
        "A few tools query public internet services to do their job, for example ASN and RIPE " +
            "routing lookups, DNS propagation across public resolvers, and the outages feed. " +
            "Those requests carry a generic client name and none of your personal details.",
    ),
    PrivacySection(
        "The AI assist",
        "The AI assist is off until you turn it on in Settings and add your own API key. When " +
            "it is on, the result text you ask it to explain is sent to the AI provider so it " +
            "can answer, under that provider's own terms. When it is off, nothing is sent.",
    ),
    PrivacySection(
        "Updates over the air",
        "The update check reads a small version file in the project's public repository and, " +
            "if you choose to update, downloads the app package from it. The check sends no " +
            "personal data.",
    ),
)

@Composable
fun PrivacyScreen() {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.PrivacyTip, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "Privacy policy",
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold, fontSize = 22.sp,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "The short version: this app keeps to itself.",
            color = MaterialTheme.colorScheme.primary, fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(18.dp))

        SECTIONS.forEach { s ->
            Text(
                s.title,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                s.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.5.sp, lineHeight = 20.sp,
            )
            Spacer(Modifier.height(16.dp))
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                "You alone are responsible for using these tools only on networks and systems " +
                    "you own or are authorized to test. See the disclaimer on the About page.",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.5.sp, lineHeight = 19.sp,
                modifier = Modifier.padding(14.dp),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

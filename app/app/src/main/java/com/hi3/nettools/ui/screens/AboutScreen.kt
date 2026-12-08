package com.hi3.nettools.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.R
import com.hi3.nettools.ui.NettoolsViewModel

private const val DESCRIPTION =
    "A network discovery and penetration-testing toolkit that runs on the phone in " +
    "your pocket. It works standalone on the device, with no server and no root, or " +
    "drives a full network engine when you have one. The suite maps networks, " +
    "fingerprints hosts, scans for exposure, inspects certificates and services, " +
    "captures and crafts traffic, opens an SSH shell, and tests credentials, with an " +
    "AI assist for reading the results."

private const val DISCLAIMER =
    "No license. Use at your own will and risk. This software is provided \"as is\", " +
    "with no warranty of any kind. The authors accept no responsibility or liability " +
    "for any damage, disruption, data loss, or legal consequence arising from its use. " +
    "You alone are responsible for using it only on networks, devices, and systems you " +
    "own or are explicitly authorized to test. Network scanning, wireless scanning, and " +
    "transmission are regulated, so follow the laws in your jurisdiction."

@Composable
fun AboutScreen(vm: NettoolsViewModel) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_brand_mark),
            contentDescription = null,
            modifier = Modifier.size(72.dp),
        )
        Spacer(Modifier.height(12.dp))
        Row {
            Text("Hi3", color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold, fontSize = 26.sp)
            Text("-", color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Light, fontSize = 26.sp)
            Text("NetTools", color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold, fontSize = 26.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Your network engineer in your pocket",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 14.sp, fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "Version ${vm.installedVersion}",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            DESCRIPTION,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp, lineHeight = 21.sp,
        )
        Spacer(Modifier.height(20.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.WarningAmber, contentDescription = null,
                        tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Disclaimer: use at your own risk",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    DISCLAIMER,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp, lineHeight = 20.sp,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "For authorized security testing and education only.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(24.dp))
    }
}

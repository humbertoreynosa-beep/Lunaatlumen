package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.auth.AuthResultState
import com.example.data.auth.GoogleSignInHelper
import com.example.ui.components.GlassCard
import com.example.ui.components.LumenAuroraBackground
import com.example.ui.components.specularTopSheen
import com.example.ui.theme.GlassTier
import com.example.ui.theme.LocalLumenColors
import com.example.ui.theme.LumenCoral
import com.example.ui.theme.LumenCyan
import com.example.ui.theme.LumenMint
import com.example.ui.theme.LumenViolet
import com.example.ui.theme.TelemetryFontFamily
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(
    onEnterLocalMode: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ext = LocalLumenColors.current
    var isSigningIn by remember { mutableStateOf(false) }
    var isCheckingSession by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(750L)
        try {
            val hasClientId = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                GoogleSignInHelper.resolveWebClientId(context) != null
            }
            if (hasClientId) {
                GoogleSignInHelper.attemptSilentSignIn(context)
            }
        } finally {
            isCheckingSession = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LumenAuroraBackground()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassCard(
                tier = GlassTier.ELEVATED,
                accentColor = LumenCyan,
                cornerBrackets = true,
                shape = RoundedCornerShape(30.dp),
                modifier = Modifier.widthIn(max = 468.dp)
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "SYS.3056 // NEURAL OS",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = TelemetryFontFamily,
                        color = LumenCyan
                    )

                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF040914),
                        border = BorderStroke(
                            1.5.dp,
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = 0.85f),
                                0.5f to LumenCyan.copy(alpha = 0.7f),
                                1f to LumenViolet.copy(alpha = 0.45f)
                            )
                        ),
                        shadowElevation = 12.dp,
                        modifier = Modifier.size(84.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_luna_core_emblem),
                            contentDescription = "Luna Core",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                        )
                    }

                    Text(
                        text = stringResource(R.string.sign_in_title),
                        style = MaterialTheme.typography.headlineMedium,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = stringResource(R.string.sign_in_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    Surface(
                        shape = CircleShape,
                        color = ext.glassSubtleFill,
                        border = BorderStroke(0.75.dp, ext.glassRimBrush)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = LumenMint,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isCheckingSession) {
                                    "Synchronizing identity matrix…"
                                } else {
                                    "Google Cloud Identity Ready"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FeatureRow(Icons.Rounded.AutoAwesome, "Conversational Neural Kernel & Full Accountability")
                        FeatureRow(Icons.Rounded.Code, "AI Image & MP4 Video Studio + Live Code Terminal")
                        FeatureRow(Icons.Rounded.Hub, "Docs, Sheets Formulas, Slides, Mail & Cloud Sync")
                    }

                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            color = LumenCoral.copy(alpha = if (ext.isDark) 0.16f else 0.12f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, LumenCoral.copy(alpha = 0.50f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("google_sign_in_error")
                        ) {
                            Text(
                                text = errorMessage.orEmpty(),
                                color = if (ext.isDark) Color(0xFFFFD8E0) else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (isSigningIn) return@Button
                            isSigningIn = true
                            errorMessage = null
                            scope.launch {
                                when (val res = GoogleSignInHelper.signInInteractive(context)) {
                                    is AuthResultState.Success -> {
                                        // FirebaseAuth listener in MainActivity transitions out of AuthScreen
                                    }
                                    AuthResultState.Cancelled -> {
                                        isSigningIn = false
                                    }
                                    is AuthResultState.Error -> {
                                        isSigningIn = false
                                        errorMessage = res.message
                                    }
                                }
                            }
                        },
                        enabled = !isSigningIn,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("google_sign_in_button")
                    ) {
                        if (isSigningIn) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.sign_in_progress))
                        } else {
                            Icon(Icons.Rounded.CloudDone, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.sign_in_button), style = MaterialTheme.typography.titleMedium)
                        }
                    }

                    OutlinedButton(
                        onClick = onEnterLocalMode,
                        enabled = !isSigningIn,
                        shape = CircleShape,
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = ext.glassSubtleFill
                        ),
                        border = BorderStroke(1.dp, ext.glassRimBrush),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("try_locally_button")
                    ) {
                        Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.try_locally_button), style = MaterialTheme.typography.labelLarge)
                    }

                    Text(
                        text = stringResource(R.string.try_locally_caption),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, text: String) {
    val ext = LocalLumenColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = ext.glassSubtleFill,
        border = BorderStroke(0.75.dp, ext.glassBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .specularTopSheen(accent = LumenCyan, tier = GlassTier.STANDARD)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = LumenCyan,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

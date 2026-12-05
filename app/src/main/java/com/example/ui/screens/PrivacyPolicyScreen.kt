package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.KuroIcons
import com.kuroanimelivewallpapers.app.R

internal const val PRIVACY_POLICY_WEB_URL = "https://codewjollyd.netlify.app/privacy"

@Immutable
internal data class PrivacyPolicySubsection(
    val title: String,
    val body: String,
)

@Immutable
internal data class PrivacyPolicySection(
    val number: Int,
    val title: String,
    val paragraphs: List<String> = emptyList(),
    val subsections: List<PrivacyPolicySubsection> = emptyList(),
)

internal fun buildOfficialPrivacyPolicySections(contactEmail: String): List<PrivacyPolicySection> = listOf(
    PrivacyPolicySection(
        number = 1,
        title = "1. Introduction",
        paragraphs = listOf(
            "Welcome to Kuro Anime Live Wallpapers 4K, developed and published by JollyD App (\"we\", \"our\", or \"us\"). We respect your privacy and are committed to protecting your information while you browse, preview, download, and apply static, live, 3D spatial, double, and matching anime wallpapers.",
            "This Privacy Policy explains what information is collected, how it is used, what permissions the app requires, and the choices available to you. If you have any questions regarding this policy, please contact us at $contactEmail.",
        ),
    ),
    PrivacyPolicySection(
        number = 2,
        title = "2. Information we collect",
        subsections = listOf(
            PrivacyPolicySubsection(
                title = "2.1 Information you provide",
                body = "You can use Kuro Anime Live Wallpapers 4K without creating an account. If you voluntarily contact us by email or submit a wallpaper request (including your email address and request details), we receive only the information you choose to send so we can review and respond to your inquiry.",
            ),
            PrivacyPolicySubsection(
                title = "2.2 App usage data",
                body = "Your bookmarked favorites, recent search terms, and preferences (such as Wi-Fi-only downloads) are stored locally on your device using Android Room and DataStore storage. To understand overall app traffic and improve wallpaper curation and ad pacing, we also use Google Analytics for Firebase to collect aggregated, pseudonymous usage events such as screen views, tab selections, wallpaper views/applies, ad decision outcomes, and anonymized search result counts. We NEVER send your raw search queries, email address, or personal identity to analytics.",
            ),
            PrivacyPolicySubsection(
                title = "2.3 Device and technical data",
                body = "When you browse wallpapers, receive remote configuration updates, or view advertisements, Google AdMob, Google’s User Messaging Platform (UMP), Google Analytics for Firebase, Firebase Remote Config, and our HTTPS content delivery networks (CDNs) may receive limited technical details including device model, Android OS version, language, screen resolution, app version, app-instance / Firebase Installation identifiers, IP-derived approximate country/region, and resettable advertising identifiers in accordance with your consent choices.",
            ),
            PrivacyPolicySubsection(
                title = "2.4 Device permissions and wallpaper features",
                body = "Kuro Anime Live Wallpapers 4K requests only the minimum permissions necessary to deliver core wallpaper functionality:\n" +
                        "• SET_WALLPAPER & Live Wallpaper Service: Used solely to apply static, 3D spatial, double, or animated live wallpapers to your Home Screen and/or Lock Screen.\n" +
                        "• Network access (INTERNET / ACCESS_NETWORK_STATE): Required to fetch wallpaper catalogs, remote configuration, and media from our servers and to respect your Wi-Fi-only download preference.\n" +
                        "• Device storage (MediaStore / legacy write access on Android 7–9): Used exclusively to save wallpapers you explicitly choose to download into your device gallery (Pictures/KuroWall). We NEVER access, read, scan, or upload your personal photos, media library, contacts, or private files.",
            ),
        ),
    ),
    PrivacyPolicySection(
        number = 3,
        title = "3. How we use data",
        paragraphs = listOf(
            "We use the limited data described above to:",
            "• Deliver, cache, and render high-resolution 4K, Live, 3D Spatial, Double, and Matching wallpapers tailored to your device screen.\n" +
                    "• Measure aggregated app traffic, screen engagement, and feature performance via Google Analytics for Firebase so we can improve stability, loading speed, and content curation.\n" +
                    "• Remotely manage non-personal feature flags and ad frequency limits via Firebase Remote Config to keep the app policy-safe and responsive without requiring an app update.\n" +
                    "• Remember your local favorites, search history, and download/installer settings on your device.\n" +
                    "• Review and respond to support emails, wallpaper requests, and copyright/attribution inquiries.\n" +
                    "• Display relevant or non-personalized advertisements in accordance with your regional consent preferences to keep the app free to use.",
        ),
    ),
    PrivacyPolicySection(
        number = 4,
        title = "4. Advertising and third-party services",
        paragraphs = listOf(
            "To support ongoing development, server bandwidth, and app quality monitoring, Kuro Anime Live Wallpapers 4K integrates the following Google services:",
            "• Google AdMob: Serves banner, native, interstitial, and rewarded advertisements. AdMob may use resettable advertising identifiers, IP-derived approximate location, and ad interaction signals to deliver personalized or non-personalized ads in accordance with your consent choices.\n" +
                    "• Google User Messaging Platform (UMP): Manages GDPR/EEA/UK and applicable regional privacy consent prompts and records your ad consent preferences (Google Consent Mode v2).\n" +
                    "• Google Analytics for Firebase: Collects aggregated, pseudonymous usage metrics (such as screen views, tab selections, wallpaper views/applies, and ad pacing diagnostics; never raw search queries or personally identifiable information) to measure traffic and improve app performance.\n" +
                    "• Firebase Remote Config: Delivers non-personal remote configuration parameters (such as feature toggles and ad cooldown/frequency caps) to adjust app behavior safely over the air.",
            "These Google and Firebase services process data under Google’s Privacy Policy (https://policies.google.com/privacy) and Firebase Privacy and Security documentation (https://firebase.google.com/support/privacy).",
        ),
    ),
    PrivacyPolicySection(
        number = 5,
        title = "5. External content and services",
        paragraphs = listOf(
            "Wallpapers, previews, and catalog metadata are delivered over secure HTTPS connections from external content delivery networks (CDNs) and cloud media hosts. Our app may also include links to external web pages (such as this online Privacy Policy) or open your device’s email/share apps.",
            "We are not responsible for the privacy practices or content of external websites or third-party applications you choose to open outside Kuro Anime Live Wallpapers 4K.",
        ),
    ),
    PrivacyPolicySection(
        number = 6,
        title = "6. Data storage and retention",
        paragraphs = listOf(
            "Favorites, local settings, search history, and temporary image/video caches are stored locally on your device using Android Room and DataStore storage. You can remove cached thumbnails and temporary live video files at any time via Settings → Clear Cache, or erase all local app data by clearing app storage or uninstalling the application.",
            "Support emails sent to us are retained only as long as needed to address your request or comply with legal obligations. Advertising, consent, analytics, and remote configuration data processed by Google AdMob, Google’s User Messaging Platform (UMP), Google Analytics for Firebase, and Firebase Remote Config follows Google’s standard retention schedules.",
        ),
    ),
    PrivacyPolicySection(
        number = 7,
        title = "7. Data backup and synchronization",
        paragraphs = listOf(
            "Kuro Anime Live Wallpapers 4K does not operate a proprietary user account or private cloud sync server for personal data. Local preferences and saved records remain on your device and may be included in standard Android system backups only if you have enabled device backup in your Android system settings.",
        ),
    ),
    PrivacyPolicySection(
        number = 8,
        title = "8. Data sharing and transfers",
        paragraphs = listOf(
            "We do not sell, rent, or trade your personal information to third parties. Limited technical, aggregated analytics, configuration, and advertising data is shared only with Google AdMob, Google’s User Messaging Platform (UMP), Google Analytics for Firebase, and Firebase Remote Config strictly to manage ad consent, serve advertisements, measure aggregated app usage, and deliver remote configuration, while standard HTTPS requests are sent to external content delivery networks (CDNs) to fetch wallpaper catalogs and media, or when required by applicable law.",
            "Because our advertising, Firebase, and CDN infrastructure providers operate globally, technical data may be processed on servers located outside your country of residence under appropriate data protection safeguards.",
        ),
    ),
    PrivacyPolicySection(
        number = 9,
        title = "9. Your rights and choices",
        paragraphs = listOf(
            "Depending on your region (including the EEA, UK, and California), you have rights regarding your data and advertising preferences:",
            "• Ad Consent Preferences: Where required by law, you can update or withdraw your personalized ad consent at any time via Settings → Ad Privacy Options.\n" +
                    "• Advertising ID Controls: You may reset or delete your Android Advertising ID in your device’s Settings → Google → Ads.\n" +
                    "• Local Data & Permissions: You can clear cached files in Settings, delete saved favorites inside the app, or revoke optional permissions in Android Settings.\n" +
                    "• Access & Deletion Requests: You may contact us at $contactEmail to request access to or deletion of any email correspondence you have sent us.",
        ),
    ),
    PrivacyPolicySection(
        number = 10,
        title = "10. Information security",
        paragraphs = listOf(
            "We use industry-standard technical and organizational measures—including encrypted HTTPS/TLS connections for all wallpaper catalog and media transfers, strict least-privilege Android permissions, and scoped storage APIs—to safeguard your experience. While no electronic transmission or storage system is 100% immune to risk, we continuously review our security practices.",
        ),
    ),
    PrivacyPolicySection(
        number = 11,
        title = "11. Children’s privacy",
        paragraphs = listOf(
            "Kuro Anime Live Wallpapers 4K is not directed to children under the age of 13 (or the minimum age required by applicable local law). We do not knowingly collect personally identifiable information from children under 13. If you are a parent or guardian and believe your child has provided personal information to us via email or support channels, please contact us at $contactEmail so we can promptly delete it.",
        ),
    ),
    PrivacyPolicySection(
        number = 12,
        title = "12. Contact us",
        paragraphs = listOf(
            "If you have any questions, privacy requests, or feedback about Kuro Anime Live Wallpapers 4K, please contact JollyD App at:\nEmail: $contactEmail",
            "Copyright & Content Removal Requests: All fan artworks and live loops belong to their respective creators and copyright holders. If you are a rights holder and would like artist attribution updated or specific content removed, please email $contactEmail with the wallpaper title/identifier and verification of ownership, and we will review and process your request promptly.",
        ),
    ),
    PrivacyPolicySection(
        number = 13,
        title = "13. Changes to this policy",
        paragraphs = listOf(
            "We may update this Privacy Policy from time to time to reflect changes in our app features, third-party SDKs, or legal requirements. Any updates will be published within the app and on our web page with a revised \"Last updated\" date. Continued use of the app after changes take effect indicates your acceptance of the updated policy.",
        ),
    ),
)

private val TopBarDark = Color(0xFF0A0A0F)
private val DocumentWhite = Color(0xFFFFFFFF)
private val HeadingInk = Color(0xFF111827)
private val BodyInk = Color(0xFF1F2937)
private val MutedDocInk = Color(0xFF4B5563)
private val DocDivider = Color(0xFFE5E7EB)
private val LinkAccent = Color(0xFF1D4ED8)

@Composable
fun PrivacyPolicyScreen(
    onBack: () -> Unit,
    onOpenWebFailed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val uriHandler = LocalUriHandler.current
    val contactEmail = stringResource(id = R.string.support_contact_email)
    val policySections = remember(contactEmail) {
        buildOfficialPrivacyPolicySections(contactEmail)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DocumentWhite)
            .testTag("privacy_policy_screen"),
    ) {
        // Dark Top Bar (#0A0A0F) with Back button and white title
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(TopBarDark)
                .statusBarsPadding()
                .displayCutoutPadding()
                .heightIn(min = 56.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("privacy_policy_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(id = R.string.privacy_policy_back_cd),
                    tint = Color.White,
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(id = R.string.privacy_policy_title),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 19.sp,
                ),
                color = Color.White,
                maxLines = 1,
            )
        }

        // Pure White Scrollable Document Body
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(DocumentWhite),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 24.dp,
                    bottom = 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .navigationBarsPadding()
                    .testTag("privacy_policy_document_list"),
            ) {
                item(key = "privacy_doc_header") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(id = R.string.privacy_policy_title),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = HeadingInk,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(id = R.string.privacy_policy_subtitle),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            ),
                            color = MutedDocInk,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider(color = DocDivider)
                    }
                }

                items(
                    items = policySections,
                    key = { section -> "privacy_section_${section.number}" },
                ) { section ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 22.sp,
                            ),
                            color = HeadingInk,
                        )

                        section.paragraphs.forEach { paragraph ->
                            Text(
                                text = paragraph,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 14.sp,
                                    lineHeight = 21.sp,
                                ),
                                color = BodyInk,
                            )
                        }

                        section.subsections.forEach { sub ->
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Text(
                                    text = sub.title,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        lineHeight = 20.sp,
                                    ),
                                    color = HeadingInk,
                                )
                                Text(
                                    text = sub.body,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 14.sp,
                                        lineHeight = 21.sp,
                                    ),
                                    color = BodyInk,
                                )
                            }
                        }
                    }
                }

                item(key = "privacy_open_web_footer") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        HorizontalDivider(color = DocDivider)
                        Spacer(modifier = Modifier.height(18.dp))
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    uriHandler.openUri(PRIVACY_POLICY_WEB_URL)
                                }.onFailure {
                                    onOpenWebFailed()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, LinkAccent.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = LinkAccent,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("privacy_policy_open_web_button"),
                        ) {
                            Icon(
                                imageVector = KuroIcons.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(id = R.string.privacy_policy_open_web),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

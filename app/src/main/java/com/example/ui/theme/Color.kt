package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// =============================================================================
// EchoAssist Design System v2 — Forest Green · Cream · Coral (60–30–10 Rule)
// =============================================================================

// 60% Canvas & Surfaces (Warm Layered Cream — zero stark #FFFFFF)
val CreamCanvas = Color(0xFFF3ECE0)       // Warm cream app background
val PureCard = Color(0xFFFBF6EC)          // Soft ivory-cream cards, sheets, bottom bar
val CreamSurfaceVariant = Color(0xFFEBE2D3) // Subtle recessed cream input/chip neutral
val WarmBorder = Color(0xFFDFD4C2)        // Hairline 1dp warm border / divider

// 30% Brand Primary (Forest Green + Sage Tint)
val ForestGreen = Color(0xFF1B4332)       // Primary CTAs, active pill icon/label, AI On
val ForestGreenDark = Color(0xFF122E22)   // Deeper shade for pressed states / headers
val ForestGreenMid = Color(0xFF2D6A4F)    // Secondary organic accent
val SageTint = Color(0xFFE8F1EC)          // Soft pill fill, AI bubble bg, active nav pill
val SageBorder = Color(0xFFCFE0D6)        // Subtle outline on sage-tinted surfaces

// 10% Accent / Alerts (Warm Coral)
val WarmCoral = Color(0xFFE76F51)         // Spam badges, End Call, urgent alerts
val CoralDark = Color(0xFFC85539)         // High-contrast coral text on CoralTint
val CoralTint = Color(0xFFFDEEE9)         // Soft spam pill bg, danger subtle surface

// Delivery / Category Soft Tints (Calm, earthy — never neon)
val WarmAmber = Color(0xFFD97706)         // Delivery icon & text
val AmberTint = Color(0xFFFEF3C7)         // Delivery soft pill background
val SlateBlueTint = Color(0xFFE7EEF2)     // Work call subtle tint
val SlateBlueInk = Color(0xFF315266)      // Work call icon & text
val WarmTaupeTint = Color(0xFFF1ECE4)     // Personal call subtle tint
val WarmTaupeInk = Color(0xFF5D5346)      // Personal call icon & text

// Typography Inks (WCAG AAA on Cream/White)
val CharcoalInk = Color(0xFF1A1F1C)       // Headlines, caller names, primary body copy
val MutedSlate = Color(0xFF5C6660)        // Subtitles, timestamps, helper copy
val SubtleInk = Color(0xFF88928B)         // Footer metadata & placeholders

// Optional Dark Mode (calm deep forest — only if explicitly requested)
val DarkForestBg = Color(0xFF111613)
val DarkForestSurface = Color(0xFF1A221D)
val DarkForestVariant = Color(0xFF242E28)
val DarkForestBorder = Color(0xFF2E3B33)
val DarkForestText = Color(0xFFF5F3EE)
val DarkForestMuted = Color(0xFFA2AEA6)

// Legacy semantic aliases mapped cleanly to v2 tokens (zero neon indigo/purple left)
val EchoIndigo = ForestGreen
val EchoIndigoDark = ForestGreenDark
val EchoIndigoLight = Color(0xFF74A88D)
val EchoIndigoContainerLight = SageTint
val EchoIndigoContainerDark = Color(0xFF1F382B)

val EchoEmerald = ForestGreen
val EchoEmeraldDark = ForestGreenDark
val EchoEmeraldContainerLight = SageTint
val EchoEmeraldContainerDark = Color(0xFF1B3A2B)

val EchoAmber = WarmAmber
val EchoAmberDark = Color(0xFFB45309)
val EchoAmberContainerLight = AmberTint
val EchoAmberContainerDark = Color(0xFF4A3106)

val EchoCoral = WarmCoral
val EchoCoralDark = CoralDark
val EchoCoralContainerLight = CoralTint
val EchoCoralContainerDark = Color(0xFF4D231A)

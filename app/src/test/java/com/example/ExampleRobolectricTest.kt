package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.UserRules
import com.example.data.model.VipContact
import com.example.data.telephony.ForwardingHelper
import com.example.data.telephony.ScreeningRulesBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `encodeTelUri encodes hash as percent23`() {
    val uri = ForwardingHelper.encodeTelUri("*67*04045900249#")
    val raw = uri.toString()
    assertEquals("tel:*67*04045900249%23", raw)
    assertTrue(raw.endsWith("%23"))
    assertFalse(raw.contains("#"))
  }

  @Test
  fun `screeningRulesBridge round trips snapshot and repeated call window`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    ScreeningRulesBridge.writeSnapshot(
      context = context,
      rules = UserRules(
        meetingMode = true,
        traiSmartSplit = true,
        blockedPrefixes = listOf("+91140", "+911800")
      ),
      vips = listOf(VipContact(id = "v1", name = "Amma", phone = "94401 77621", bypassAi = true))
    )
    val snapshot = ScreeningRulesBridge.readSnapshot(context)
    assertTrue(snapshot.meetingMode)
    assertTrue(snapshot.trai140Block)
    assertEquals(listOf("+91140", "+911800"), snapshot.blockedPrefixes)
    assertEquals("+919440177621", snapshot.vipContacts.first().phone)

    val t0 = 1_700_000_000_000L
    assertFalse(ScreeningRulesBridge.recordAndCheckRepeatedCall(context, "98480 41235", nowMs = t0))
    assertTrue(ScreeningRulesBridge.recordAndCheckRepeatedCall(context, "+919848041235", nowMs = t0 + 90_000L))
  }

  @Test
  fun `voiceServerClient extracts detailed outbound errors`() {
    val client = com.example.data.supabase.VoiceServerClient("https://voice.example.com")

    val directMsg = client.extractErrorMessage(
      body = """{"ok":false,"message":"Set PUBLIC_WSS_HOST on the voice server"}""",
      code = 502,
      fallback = "Could not place outbound call"
    )
    assertEquals("Set PUBLIC_WSS_HOST on the voice server", directMsg)

    val nestedRestException = client.extractErrorMessage(
      body = """{"ok":false,"message":"Failed to place outbound call.","exotel":{"raw":{"RestException":{"Message":"Invalid Auth Token"}}}}""",
      code = 502,
      fallback = "Could not place outbound call"
    )
    assertEquals("Invalid Auth Token", nestedRestException)

    val nestedOnly = client.extractErrorMessage(
      body = """{"ok":false,"exotel":{"raw":{"RestException":{"Message":"Invalid Auth Token"}}}}""",
      code = 502,
      fallback = "Could not place outbound call"
    )
    assertEquals("Invalid Auth Token", nestedOnly)

    val notFound = client.extractErrorMessage(
      body = "",
      code = 404,
      fallback = "Could not place outbound call"
    )
    assertTrue(notFound.contains("endpoint not found", ignoreCase = true))
    assertTrue(notFound.contains("Render", ignoreCase = true))
  }

  @Test
  fun `echoLocalStore forwardingConfirmed defaults to false and persists changes`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = com.example.data.local.EchoLocalStore(context)
    store.clearAll()

    assertFalse(store.isForwardingConfirmed())
    assertEquals(0L, store.loadForwardingConfirmedAt())

    store.saveForwardingConfirmed(true)
    assertTrue(store.isForwardingConfirmed())
    assertTrue(store.loadForwardingConfirmedAt() > 0L)

    store.saveForwardingConfirmed(false)
    assertFalse(store.isForwardingConfirmed())
    assertEquals(0L, store.loadForwardingConfirmedAt())
  }

  @Test
  fun `voiceServerClient parseHealthJson distinguishes outdated v1 from ready v2`() {
    val client = com.example.data.supabase.VoiceServerClient("https://voice.example.com")

    val v1 = client.parseHealthJson(
      """{"ok":true,"exophone":"04045900249","sttModel":"saaras:v3","ttsModel":"bulbul:v3","llmModel":"sarvam-105b-conversations","sarvamReady":true,"llmReady":true,"supabaseReady":true}"""
    )
    assertTrue(v1.ok)
    assertFalse(v1.outboundReady)
    assertFalse(v1.liveAudioBridgeReady)
    assertFalse(v1.exotelOutboundReady)

    val v2 = client.parseHealthJson(
      """{"ok":true,"exophone":"04045900249","sampleRate":16000,"sttModel":"saaras:v4","ttsModel":"bulbul:v4-flash","llmModel":"gemini-2.5-flash","sarvamReady":true,"llmReady":true,"supabaseReady":true,"outboundReady":true,"takeoverReady":true,"liveAudioBridgeReady":true,"exotelOutboundReady":true,"publicWssHostSet":true}"""
    )
    assertTrue(v2.ok)
    assertEquals(16000, v2.sampleRate)
    assertTrue(v2.outboundReady)
    assertTrue(v2.takeoverReady)
    assertTrue(v2.liveAudioBridgeReady)
    assertTrue(v2.exotelOutboundReady)
    assertTrue(v2.publicWssHostSet)
  }
}


package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.RemoteLlmClient
import org.junit.Assert.assertEquals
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
  fun `remote agent parser accepts device status and settings actions`() {
    val actions = listOf("RAM_STATUS", "STORAGE_STATUS", "DEVICE_INFO", "RECENT_DOWNLOADS", "OPEN_SETTINGS")
    for (act in actions) {
      val d = RemoteLlmClient.parseAgentDecision("""{"action":"$act","target":"WIFI","reply":"Checking"}""")
      assertEquals("Expected $act to be accepted", act, d.action)
    }
  }

  @Test
  fun `remote agent parser extracts multi step plan`() {
    val json = """{"plan":["Open YouTube","Tap Search","Type tech news"],"action":"OPEN_APP","target":"YouTube","reply":"Opening YouTube","done":false}"""
    val d = RemoteLlmClient.parseAgentDecision(json)
    assertEquals("OPEN_APP", d.action)
    assertEquals(listOf("Open YouTube", "Tap Search", "Type tech news"), d.plan)
  }
}

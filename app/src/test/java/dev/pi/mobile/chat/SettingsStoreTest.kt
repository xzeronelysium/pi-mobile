package dev.pi.mobile.chat

import org.junit.Assert.*
import org.junit.Test

class SettingsStoreTest {
  @Test fun transientChangesDoNotWriteAndAdvancedIsDurable() {
    var disk: Map<String, String> = emptyMap()
    var writes = 0
    val store = SettingsStore({ disk }, { disk = it; writes++ })
    val state = SettingsUiState(advancedTools = true)
    store.record(state)
    assertEquals(1, writes)
    // Typing in a sheet is chrome, not a preference: it must not hit disk.
    store.record(state.copy(modelQuery = "typing"))
    assertEquals(1, writes)
    store.record(state.copy(advancedTools = false))
    assertFalse(store.restore().advancedTools)
  }

  @Test fun restartRestoresPreferencesWithoutTransientOrSecretState() {
    var disk: Map<String, String> = emptyMap()
    val store = SettingsStore({ disk }, { disk = it })
    val chosen = SettingsUiState(selectedProvider = "openai", selectedModel = "gpt", effort = "High",
      advancedTools = true, modelQuery = "query")
    store.record(chosen)
    val restored = SettingsStore({ disk }, { disk = it }).restore()
    assertEquals("openai", restored.selectedProvider)
    assertEquals("gpt", restored.selectedModel)
    assertEquals("High", restored.effort)
    assertEquals(true, restored.advancedTools)
    assertEquals("", restored.modelQuery)
  }
}

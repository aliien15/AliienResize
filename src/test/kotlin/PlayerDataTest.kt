package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.data.PlayerDataService
import com.aliiensmp.aliienResize.database.options.None
import java.util.concurrent.CompletableFuture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`

class PlayerDataTest : PluginFixture() {
    @Test
    fun `failed saves preserve cached data until a successful retry`() {
        val service = PlayerDataService(plugin)
        val id = player.uniqueId
        assertTrue(service.savePlayer(id).join())
        val data = service.getPlayerData(id)
        data.scale = 0.5
        val ready = CompletableFuture<Boolean>()
        `when`(plugin.databaseReady).thenReturn(ready)
        val pending = service.savePlayer(id)
        assertFalse(pending.isDone)
        ready.complete(false)
        assertFalse(pending.join())
        assertSame(data, service.getPlayerData(id))
        val db = None()
        `when`(plugin.databaseReady).thenReturn(db.init())
        `when`(plugin.databaseProvider).thenReturn(db)
        assertTrue(service.savePlayer(id).join())
        assertNull(db.loadScale(id).join())
        assertEquals(1.0, service.getPlayerData(id).scale)
        service.clearCache()
        assertTrue(service.savePlayer(id).join())
    }

    @Test
    fun `exceptional database startup retains the unsaved scale`() {
        val service = PlayerDataService(plugin)
        val id = player.uniqueId
        service.getPlayerData(id).scale = 1.75
        `when`(plugin.databaseReady)
            .thenReturn(CompletableFuture.failedFuture(IllegalStateException("offline")))
        assertFalse(service.savePlayer(id).join())
        assertEquals(1.75, service.getPlayerData(id).scale)
    }

    @Test
    fun `late save does not evict a replacement cache entry`() {
        val service = PlayerDataService(plugin)
        val id = player.uniqueId
        val ready = CompletableFuture<Boolean>()
        `when`(plugin.databaseReady).thenReturn(ready)
        `when`(plugin.databaseProvider).thenReturn(None())
        service.getPlayerData(id).scale = 0.5
        val pending = service.savePlayer(id)
        service.clearCache()
        val replacement = service.getPlayerData(id)
        replacement.scale = 1.5
        ready.complete(true)
        assertTrue(pending.join())
        assertSame(replacement, service.getPlayerData(id))
    }
}

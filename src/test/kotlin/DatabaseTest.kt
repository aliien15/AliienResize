package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.database.options.*
import com.aliiensmp.core.AliienCore
import com.aliiensmp.core.database.DatabaseManager
import com.aliiensmp.core.lib.hikari.HikariConfig
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mockStatic

class DatabaseTest {
    @ParameterizedTest
    @ValueSource(strings = ["H2", "SQLite", "MySQL", "MariaDB"])
    fun `upserts replace only the selected player`(dialect: String) {
        val provider =
            when (dialect) {
                "SQLite" -> SQLite()
                "MySQL" -> MySQL()
                "MariaDB" -> MariaDB()
                else -> H2()
            }
        val db = DatabaseManager()
        db.connect(
            HikariConfig().apply {
                jdbcUrl =
                    if (dialect == "SQLite") "jdbc:sqlite::memory:"
                    else "jdbc:h2:mem:scales;MODE=MySQL"
                maximumPoolSize = 1
            }
        )
        try {
            mockStatic(AliienCore::class.java).use { core ->
                core.`when`<DatabaseManager> { AliienCore.getDatabase() }.thenReturn(db)
                val first = UUID.randomUUID()
                val second = UUID.randomUUID()
                assertTrue(provider.init().join())
                assertTrue(provider.init().join())
                assertNull(provider.loadScale(first).join())
                assertTrue(provider.saveScale(first, 0.5).join())
                assertTrue(provider.saveScale(second, 2.0).join())
                assertTrue(provider.saveScale(first, 1.25).join())
                assertEquals(1.25, provider.loadScale(first).join())
                assertEquals(2.0, provider.loadScale(second).join())
            }
        } finally {
            db.disconnect()
        }
    }
}

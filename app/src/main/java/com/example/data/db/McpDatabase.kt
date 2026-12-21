package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [McpServerEntity::class, RpcLogEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class McpDatabase : RoomDatabase() {
    abstract fun mcpDao(): McpDao

    companion object {
        @Volatile
        private var instance: McpDatabase? = null

        fun getInstance(context: Context): McpDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    McpDatabase::class.java,
                    "mcp_bridge.db",
                ).build().also { instance = it }
            }
    }
}

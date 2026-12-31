package com.multiai.browser.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface TabVisitedSitesDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: TabVisitedSiteEntity)

    @Query("SELECT domain FROM tab_visited_sites WHERE tabId = :tabId")
    suspend fun getVisitedSites(tabId: String): List<String>

    @Query("DELETE FROM tab_visited_sites WHERE tabId = :tabId")
    suspend fun clearTab(tabId: String)

    @Query("DELETE FROM tab_visited_sites")
    suspend fun clearAll()
}

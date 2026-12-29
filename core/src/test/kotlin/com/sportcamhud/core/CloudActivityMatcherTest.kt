package com.sportcamhud.core

import com.sportcamhud.core.garmin.ActivityCandidate
import com.sportcamhud.core.garmin.CloudActivityMatcher
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CloudActivityMatcherTest {
    private fun a(id: String, start:Long,end:Long) = ActivityCandidate(id,"garmin",id,"cycling",start,end,(end-start)/1000.0)
    @Test fun shortClipsInsideLongRide() {
        val ride=a("1",0,7200000)
        val unrelated=a("2",8000000,9000000)
        val clips=listOf(CloudActivityMatcher.Clip(3000000,3060000),CloudActivityMatcher.Clip(4000000,4100000))
        assertEquals(ride,CloudActivityMatcher.best(listOf(unrelated,ride),clips))
    }
    @Test fun separateActivitiesDoNotStartOneExport() {
        val clips=listOf(CloudActivityMatcher.Clip(100000,200000),CloudActivityMatcher.Clip(9000000,9100000))
        assertNull(CloudActivityMatcher.best(listOf(a("1",0,300000),a("2",8900000,9200000)),clips))
    }
    @Test fun ambiguousDuplicateRecordsStop() {
        val clips=listOf(CloudActivityMatcher.Clip(100000,200000))
        assertNull(CloudActivityMatcher.best(listOf(a("1",0,300000),a("2",5000,305000)),clips))
    }
}

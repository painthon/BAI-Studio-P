package com.bai.studio.data

import com.bai.studio.data.db.DeviceCategory
import com.bai.studio.data.repository.BleFingerprintClassifier
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceRepositoryClassifierTest {

    @Test
    fun `classifies Apple AirTag via SIG Company ID and Continuity bytes on random MAC`() {
        val metadata = """{"confirmed_hardware":false,"recon_mode":true,"company_ids":[76],"mfg_data":{"76":"121910A1B2C3D4E5"},"service_uuids":["FD44"]}"""
        val (manufacturer, category, subType) = BleFingerprintClassifier.classify(
            mac = "DE:AD:BE:EF:11:22",
            name = null,
            metadata = metadata
        )
        assertEquals("Apple", manufacturer)
        assertEquals(DeviceCategory.TRACKER, category)
        assertEquals("Apple AirTag / FindMy", subType)
    }

    @Test
    fun `classifies Samsung SmartTag and Google Fast Pair via service UUID`() {
        val smartTag = BleFingerprintClassifier.classify(
            mac = "FA:KE:11:22:33:44",
            name = null,
            metadata = """{"service_uuids":["FD5A"]}"""
        )
        assertEquals("Samsung", smartTag.first)
        assertEquals(DeviceCategory.TRACKER, smartTag.second)
        assertEquals("Samsung SmartTag", smartTag.third)

        val googleTracker = BleFingerprintClassifier.classify(
            mac = "FA:KE:55:66:77:88",
            name = null,
            metadata = """{"company_ids":[224],"service_uuids":["FE2C"]}"""
        )
        assertEquals("Google", googleTracker.first)
        assertEquals(DeviceCategory.TRACKER, googleTracker.second)
    }
}

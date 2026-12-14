package com.meloadryan.auditkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ApiUrlPolicyTest {
    @Test fun localDevelopmentKeepsUsbAddress() {
        assertEquals("http://127.0.0.1:8000/api/health/",
            ApiUrlPolicy.endpoint("http://127.0.0.1:8000", true, "/api/health/").toString())
    }
    @Test fun productionUsesHttpsForPhotosAndRequests() {
        assertEquals("https://auditkm.up.railway.app/api/trips/1/audit-reports/1/photos/end/",
            ApiUrlPolicy.endpoint("https://auditkm.up.railway.app/", false,
                "/api/trips/1/audit-reports/1/photos/end/").toString())
    }
    @Test fun productionRejectsMissingOrLocalConfiguration() {
        for (url in listOf("", "http://api.site.com", "https://127.0.0.1", "https://api.invalid")) {
            assertThrows(IllegalArgumentException::class.java) { ApiUrlPolicy.base(url, false) }
        }
    }
    @Test fun rejectsCredentialsAndApiPrefixInOrigin() {
        for (url in listOf("https://user:pass@api.site.com", "https://api.site.com/api", "https://api.site.com?key=x")) {
            assertThrows(IllegalArgumentException::class.java) { ApiUrlPolicy.base(url, false) }
        }
    }
    @Test fun rejectsChangingDestinationOrEscapingApi() {
        for (path in listOf("https://other.site.com/api/", "//other.site.com/api/", "/api/../../admin/", "/admin/")) {
            assertThrows(IllegalArgumentException::class.java) {
                ApiUrlPolicy.endpoint("https://api.site.com", false, path)
            }
        }
    }
}

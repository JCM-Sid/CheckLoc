package fr.ddcm.checkloc

import org.junit.Assert.*
import org.junit.Test

class DeliveryTest {
    @Test fun onlyCreatedConfirms() {
        assertEquals(Delivery.CONFIRMED, Delivery.fromHttp(201))
        assertEquals(Delivery.BLOCKED, Delivery.fromHttp(200))
    }
    @Test fun retriesOutageAndNetworkFailures() {
        for (code in listOf(-1, 408, 425, 429, 500, 502, 503, 504))
            assertEquals(Delivery.RETRY, Delivery.fromHttp(code))
    }
    @Test fun keepsRejectedPointsWithoutRetryLoop() {
        for (code in listOf(401, 403, 409, 422))
            assertEquals(Delivery.BLOCKED, Delivery.fromHttp(code))
    }
}

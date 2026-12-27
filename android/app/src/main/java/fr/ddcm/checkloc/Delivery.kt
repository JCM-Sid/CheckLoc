package fr.ddcm.checkloc

enum class Delivery {
    CONFIRMED, RETRY, BLOCKED;

    companion object {
        fun fromHttp(code: Int): Delivery = when (code) {
            201 -> CONFIRMED
            -1, 408, 425, 429, in 500..599 -> RETRY
            else -> BLOCKED
        }
    }
}

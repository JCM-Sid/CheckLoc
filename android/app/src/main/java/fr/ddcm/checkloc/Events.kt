package fr.ddcm.checkloc

class Events(private val watched: Set<String>) {
    private val last = mutableMapOf<String, Long>()
    fun connected(address: String) { last.remove(address) }
    fun disconnected(address: String, elapsed: Long): Boolean {
        if (address !in watched) return false
        val previous = last[address]
        if (previous != null && elapsed - previous < 15000) return false
        last[address] = elapsed
        return true
    }
}

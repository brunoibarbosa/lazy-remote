package dev.lazyremote.client

/** The Android Keystore in memory, with the faults a real one can have. */
internal class FakeVault : KeyVault {
    val keys = mutableSetOf<String>()
    val broken = mutableSetOf<String>()
    var creations = 0
    var creationFails = false
    var newKeysBroken = false
    var deletionFails = false

    /** How many of the next signatures fail, whatever the key. */
    var failures = 0

    override fun create(alias: String) {
        check(!creationFails) { "no key storage" }
        creations++
        keys += alias
        if (newKeysBroken) broken += alias else broken -= alias
    }

    override fun testSignature(alias: String) {
        check(alias in keys && alias !in broken) { "cannot sign" }
        if (failures > 0) {
            failures--
            error("cannot sign now")
        }
    }

    override fun delete(alias: String) {
        check(!deletionFails) { "cannot delete" }
        keys -= alias
        broken -= alias
    }
}

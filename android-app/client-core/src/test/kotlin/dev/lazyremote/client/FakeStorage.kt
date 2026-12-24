package dev.lazyremote.client

/** A preferences file in memory, which keeps its content between the objects that use it, like the app restarting. */
internal class FakeStorage(vararg initial: Pair<String, String>) : KeyValueStorage {
    val values = mutableMapOf(*initial)

    override fun read(key: String): String? = values[key]

    override fun keys(): Set<String> = values.keys.toSet()

    override fun write(changes: Map<String, String?>) {
        for ((key, value) in changes) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }
}

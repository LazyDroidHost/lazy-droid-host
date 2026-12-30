package io.github.lazydroidhost.app.git

import io.github.lazydroidhost.app.program.ValueStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The passwords and private keys for the git servers, by their IDs. */
class GitSecrets(private val storage: ValueStorage) {
    private val _known = MutableStateFlow(storage.keys())

    /** Which servers have one. After a backup, or on a phone that lost its key for them, there is none. */
    val known: StateFlow<Set<String>> = _known.asStateFlow()

    operator fun get(id: String): String? = storage.read(id)

    @Synchronized
    fun save(id: String, secret: String?) {
        storage.write(id, secret)
        _known.value = storage.keys()
    }
}

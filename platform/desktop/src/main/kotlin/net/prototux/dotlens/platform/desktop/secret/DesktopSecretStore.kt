package net.prototux.nothingeven.platform.desktop.secret

import java.nio.file.Path
import net.prototux.nothingeven.core.data.SecretStore

enum class SecretBackend {
    /** The desktop keyring over D-Bus. */
    SecretService,

    /** [PassphraseFileSecretStore]: the UI should say that secrets are in a passphrase-protected file. */
    EncryptedFile,
}

/** The desktop's [SecretStore] and where it keeps the secrets. */
class DesktopSecrets(val backend: SecretBackend, val store: SecretStore)

/**
 * Picks the desktop SecretStore (decision D9): the freedesktop Secret Service when the session bus has one,
 * otherwise [PassphraseFileSecretStore] in `dataDir/secrets.enc`, asking [passphrase] when first needed (the
 * reason is logged). Blocks while probing the bus; call it off the UI thread.
 */
fun desktopSecrets(dataDir: Path, passphrase: suspend () -> CharArray?, log: (String) -> Unit = {}): DesktopSecrets =
    pickSecrets(dataDir, passphrase, log) { DbusSecretServiceBus.connect() }

internal fun pickSecrets(
    dataDir: Path,
    passphrase: suspend () -> CharArray?,
    log: (String) -> Unit,
    connect: () -> SecretServiceBus,
): DesktopSecrets = try {
    DesktopSecrets(SecretBackend.SecretService, SecretServiceStore(connect(), log = log))
} catch (e: SecretServiceException) {
    log("secrets: no Secret Service (${e.message}); using the passphrase-protected file")
    val file = dataDir.resolve(PassphraseFileSecretStore.FILE_NAME)
    DesktopSecrets(SecretBackend.EncryptedFile, PassphraseFileSecretStore(file, passphrase, log = log))
}

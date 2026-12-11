package dev.filippo.groove.desktop.linux

import dev.filippo.groove.desktop.SecretBackend
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant

/** Stores credentials in the Freedesktop Secret Service (`org.freedesktop.secrets`) over session D-Bus. */
class LinuxKeyringBackend private constructor(
    private val connection: DBusConnection?,
    private val service: SecretService?,
    private val collection: SecretCollection?,
) : SecretBackend {
    override val available: Boolean = connection != null && service != null && collection != null

    @Synchronized
    override fun read(key: String): String? {
        val conn = connection ?: return null
        val svc = service ?: return null
        val session = openPlainSession(svc) ?: return null
        return try {
            val found = svc.SearchItems(attributes(key))
            val unlocked = found.unlocked.ifEmpty {
                if (found.locked.isEmpty()) emptyList()
                else svc.Unlock(found.locked).unlocked
            }
            val itemPath = unlocked.firstOrNull() ?: return null
            val secrets = svc.GetSecrets(listOf(itemPath), session)
            val secret = secrets[itemPath] ?: return null
            secret.value.decodeToString()
        } finally {
            closeSession(conn, session)
        }
    }

    @Synchronized
    override fun write(key: String, value: String?) {
        val conn = connection ?: throw IllegalStateException("Secret Service unavailable")
        val svc = service ?: throw IllegalStateException("Secret Service unavailable")
        val col = collection ?: throw IllegalStateException("Secret Service collection unavailable")
        if (value == null) {
            val found = svc.SearchItems(attributes(key))
            val items = found.unlocked + found.locked
            for (path in items) {
                runCatching {
                    conn.getRemoteObject(BUS_NAME, path.path, SecretItem::class.java).Delete()
                }
            }
            return
        }
        val session = openPlainSession(svc) ?: throw IllegalStateException("Failed to open Secret Service session")
        try {
            ensureUnlocked(conn, svc)
            val props = mapOf<String, Variant<*>>(
                "org.freedesktop.Secret.Item.Label" to Variant("Groove ($key)"),
                "org.freedesktop.Secret.Item.Attributes" to Variant(attributes(key), "a{ss}"),
            )
            val secret = SecretPayload(session, ByteArray(0), value.encodeToByteArray(), "text/plain; charset=utf8")
            val result = col.CreateItem(props, secret, true)
            if (result.item.path == "/") throw IllegalStateException("Secret Service requires interactive prompt")
        } finally {
            closeSession(conn, session)
        }
    }

    private fun openPlainSession(svc: SecretService): DBusPath? =
        runCatching { svc.OpenSession("plain", Variant("")).result }.getOrNull()

    private fun ensureUnlocked(conn: DBusConnection, svc: SecretService) {
        val props = conn.getRemoteObject(BUS_NAME, DEFAULT_COLLECTION, Properties::class.java)
        val locked = runCatching { props.Get<Boolean>(COLLECTION_IFACE, "Locked") }.getOrDefault(false)
        if (locked) {
            val res = svc.Unlock(listOf(DBusPath(DEFAULT_COLLECTION)))
            if (res.unlocked.isEmpty()) throw IllegalStateException("Default keyring collection is locked")
        }
    }

    private fun closeSession(conn: DBusConnection, path: DBusPath) {
        runCatching { conn.getRemoteObject(BUS_NAME, path.path, SecretSession::class.java).Close() }
    }

    private fun attributes(key: String): Map<String, String> = mapOf("service" to SERVICE_ID, "key" to key)

    companion object {
        const val SERVICE_ID = "dev.filippo.groove"
        private const val BUS_NAME = "org.freedesktop.secrets"
        private const val SERVICE_PATH = "/org/freedesktop/secrets"
        private const val DEFAULT_COLLECTION = "/org/freedesktop/secrets/aliases/default"
        private const val COLLECTION_IFACE = "org.freedesktop.Secret.Collection"

        fun create(): LinuxKeyringBackend {
            val conn = runCatching {
                DBusConnectionBuilder.forSessionBus().withShared(false).build()
            }.getOrNull() ?: return LinuxKeyringBackend(null, null, null)
            return runCatching {
                val dbus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
                val availableOnBus = dbus.NameHasOwner(BUS_NAME) || BUS_NAME in dbus.ListActivatableNames()
                if (!availableOnBus) {
                    conn.disconnect()
                    return LinuxKeyringBackend(null, null, null)
                }
                val svc = conn.getRemoteObject(BUS_NAME, SERVICE_PATH, SecretService::class.java)
                val col = conn.getRemoteObject(BUS_NAME, DEFAULT_COLLECTION, SecretCollection::class.java)
                // Probe an unlocked session up front so headless runs fall back cleanly to plain storage.
                val session = svc.OpenSession("plain", Variant("")).result
                runCatching { conn.getRemoteObject(BUS_NAME, session.path, SecretSession::class.java).Close() }
                val props = conn.getRemoteObject(BUS_NAME, DEFAULT_COLLECTION, Properties::class.java)
                val locked = runCatching { props.Get<Boolean>(COLLECTION_IFACE, "Locked") }.getOrDefault(true)
                if (locked && svc.Unlock(listOf(DBusPath(DEFAULT_COLLECTION))).unlocked.isEmpty()) {
                    conn.disconnect()
                    return LinuxKeyringBackend(null, null, null)
                }
                LinuxKeyringBackend(conn, svc, col)
            }.getOrElse {
                runCatching { conn.disconnect() }
                LinuxKeyringBackend(null, null, null)
            }
        }
    }
}

class SecretPayload(
    @field:Position(0) @JvmField val session: DBusPath,
    @field:Position(1) @JvmField val parameters: ByteArray,
    @field:Position(2) @JvmField val value: ByteArray,
    @field:Position(3) @JvmField val contentType: String,
) : Struct()

class OpenSessionReply<A, B>(
    @field:Position(0) @JvmField val output: A,
    @field:Position(1) @JvmField val result: B,
) : Tuple()

class SearchItemsReply<A, B>(
    @field:Position(0) @JvmField val unlocked: A,
    @field:Position(1) @JvmField val locked: B,
) : Tuple()

class UnlockReply<A, B>(
    @field:Position(0) @JvmField val unlocked: A,
    @field:Position(1) @JvmField val prompt: B,
) : Tuple()

class CreateItemReply<A, B>(
    @field:Position(0) @JvmField val item: A,
    @field:Position(1) @JvmField val prompt: B,
) : Tuple()

@DBusInterfaceName("org.freedesktop.Secret.Service")
interface SecretService : DBusInterface {
    fun OpenSession(algorithm: String, input: Variant<*>): OpenSessionReply<Variant<*>, DBusPath>
    fun Unlock(objects: List<DBusPath>): UnlockReply<List<DBusPath>, DBusPath>
    fun SearchItems(attributes: Map<String, String>): SearchItemsReply<List<DBusPath>, List<DBusPath>>
    fun GetSecrets(items: List<DBusPath>, session: DBusPath): Map<DBusPath, SecretPayload>
}

@DBusInterfaceName("org.freedesktop.Secret.Collection")
interface SecretCollection : DBusInterface {
    fun CreateItem(properties: Map<String, Variant<*>>, secret: SecretPayload, replace: Boolean): CreateItemReply<DBusPath, DBusPath>
}

@DBusInterfaceName("org.freedesktop.Secret.Item")
interface SecretItem : DBusInterface {
    fun Delete(): DBusPath
}

@DBusInterfaceName("org.freedesktop.Secret.Session")
interface SecretSession : DBusInterface {
    fun Close()
}

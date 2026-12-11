package dev.filippo.groove.desktop

import dev.filippo.groove.desktop.linux.DbusMenu
import dev.filippo.groove.desktop.linux.MprisPlayer
import dev.filippo.groove.desktop.linux.MprisRoot
import dev.filippo.groove.desktop.linux.SecretCollection
import dev.filippo.groove.desktop.linux.SecretService
import dev.filippo.groove.desktop.linux.StatusNotifierItem
import org.freedesktop.dbus.Marshalling
import kotlin.test.Test
import kotlin.test.assertTrue

class DbusMarshalingTest {
    @Test
    fun allLinuxDbusInterfaceMethodSignaturesMarshalCleanly() {
        val interfaces = listOf(
            DbusMenu::class.java,
            StatusNotifierItem::class.java,
            SecretService::class.java,
            SecretCollection::class.java,
            MprisRoot::class.java,
            MprisPlayer::class.java,
        )
        for (iface in interfaces) {
            for (method in iface.declaredMethods) {
                if (method.isSynthetic || method.name == "getObjectPath") continue
                for (paramType in method.genericParameterTypes) {
                    val sig = Marshalling.getDBusType(paramType)
                    assertTrue(sig.isNotEmpty(), "${iface.simpleName}.${method.name} param $paramType")
                }
                if (method.returnType != Void.TYPE) {
                    val sig = Marshalling.getDBusType(method.genericReturnType)
                    assertTrue(sig.isNotEmpty(), "${iface.simpleName}.${method.name} return ${method.genericReturnType}")
                }
            }
        }
    }
}

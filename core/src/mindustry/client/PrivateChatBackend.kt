package mindustry.client

import arc.*
import arc.func.*
import arc.util.*
import mindustry.*
import mindustry.client.communication.*
import mindustry.client.utils.*
import mindustry.gen.*
import qol.privatechat.*
import java.math.*
import java.security.cert.*

/**
 * Связка окна «Личные сообщения» ([PrivateChatDialog]) с сетевой частью клиента. Окно - Java и не знает про Kotlin-типы
 * [Transmission] и TLS; всё, что нужно ему, торчит отсюда статическими методами.
 *
 * Две ветки:
 *  - адресные (не шифрованные) - [PrivateMessageTransmission] по id игрока;
 *  - зашифрованные - обычный TLS-канал клиента между сертификатами ([Main.connectTls]), тем же путём, что команда `!e`.
 */
object PrivateChatBackend {
    /** Доверенный собеседник по сертификату. */
    class Peer(@JvmField val serial: BigInteger, @JvmField val name: String, @JvmField val alias: String?) {
        val title: String get() = alias ?: name
    }

    @JvmStatic fun hasIdentity() = Main.keyStorage.cert() != null

    /** Доверенные сертификаты, кроме собственного. */
    @JvmStatic fun peers(): List<Peer> {
        val own = Main.keyStorage.cert()
        return Main.keyStorage.trusted().filter { it != own }.map { Peer(it.serialNumber, it.readableName, Main.keyStorage.alias(it)) }
    }

    /** Канал с этим собеседником уже поднят и рукопожатие завершено. */
    @JvmStatic fun connected(serial: BigInteger) = tlsPeer(serial)?.second?.peer?.handshakeDone == true

    private fun tlsPeer(serial: BigInteger) = Main.tlsPeers.firstOrNull { it.second.peer.expectedCert.serialNumber == serial }

    // ───────────────────────────── адресные ─────────────────────────────

    /** Отправляет адресное сообщение. [onError] - нет канала связи (нет плагина и блока сообщения/процессора). */
    @JvmStatic fun sendPrivate(toPlayerId: Int, text: String, onSent: Runnable?, onError: Runnable?) {
        if (!Main.hasRealChannel()) { onError?.run(); return }
        try {
            Main.sendOrFail(PrivateMessageTransmission(toPlayerId, text), onSent, onError)
        } catch (e: Exception) {
            Log.err(e)
            onError?.run()
        }
    }

    /** Приём адресного сообщения: чужие отбрасываются, свои эхо - тоже. */
    internal fun receivePrivate(t: PrivateMessageTransmission, senderId: Int) {
        val me = Vars.player ?: return
        if (!t.forMe(me.id) || senderId == me.id) return
        val from = Groups.player.getByID(senderId) ?: return
        val name = from.name
        PrivateChatStore.instance.add(PrivateChatStore.privateKey(senderId), name, false, false, t.text, Time.millis())
        Vars.ui.chatfrag.addMessage(
            t.text, name, ClientVars.encrypted,
            "[accent]<[white]DM[]>[] [coral][[[white]$name[coral] -> [white]${me.name}[coral]]:[white] ", t.text
        )
    }

    // ───────────────────────────── шифрованные ─────────────────────────────

    /**
     * Шифрованное сообщение собеседнику. Если канала ещё нет - поднимает TLS (запрос + рукопожатие), потом отправляет.
     * [state] получает ключ статуса: `connecting`, `handshake` (рукопожатие ещё идёт, повторить позже), `nochannel` (нет канала связи) или `failed`;
     * [onSent] - сообщение ушло (его надо записать в беседу).
     */
    @JvmStatic fun sendEncrypted(serial: BigInteger, text: String, state: Cons<String>, onSent: Runnable) {
        if (!Main.hasRealChannel()) { state.get("nochannel"); return }
        val cert: X509Certificate = Main.keyStorage.findTrusted(serial) ?: run { state.get("failed"); return }
        val existing = tlsPeer(serial)
        if (existing != null) {
            if (existing.second.peer.handshakeDone) {
                existing.first.send(MessageTransmission(text))
                onSent.run()
            } else state.get("handshake")
            return
        }
        state.get("connecting")
        Main.connectTls(cert, { comms ->
            // как в команде !e: пауза, чтобы принимающая сторона успела подготовиться
            Timer.schedule({ comms.send(MessageTransmission(text)); onSent.run() }, .1f)
        }, { state.get("failed") })
    }

    /** Приём шифрованного сообщения (зовётся из слушателя TLS-канала в [Main]). */
    internal fun receiveEncrypted(cert: X509Certificate, text: String) {
        PrivateChatStore.instance.add(PrivateChatStore.encryptedKey(cert.serialNumber.toString()), Main.keyStorage.aliasOrName(cert), true, false, text, Time.millis())
    }

    /** Запись своего исходящего (из окна и из команды `!e`). */
    @JvmStatic fun recordOutgoingEncrypted(cert: X509Certificate, text: String) {
        PrivateChatStore.instance.add(PrivateChatStore.encryptedKey(cert.serialNumber.toString()), Main.keyStorage.aliasOrName(cert), true, true, text, Time.millis())
    }
}

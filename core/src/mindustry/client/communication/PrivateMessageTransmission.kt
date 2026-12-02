package mindustry.client.communication

import mindustry.client.utils.*
import java.nio.*
import kotlin.random.*

/**
 * Личное сообщение одному игроку (UI «Личные сообщения», вкладка «Личные»).
 *
 * Адресат - id игрока на текущем сервере ([toPlayerId]); отправителя приёмная сторона берёт из `senderId` системы связи
 * (как у [ClientMessageTransmission]). Чужие клиенты расшифровать/прочесть такое сообщение могут физически (оно идёт тем же
 * каналом, что и все остальные транзакции клиента), но НЕ показывают - [forMe] отсекает чужие. Это адресация, а не шифрование:
 * для тайны есть вкладка «Шифр» (TLS по сертификатам, `MessageTransmission`).
 */
class PrivateMessageTransmission : Transmission {

    override var id = Random.nextLong()
    override val secureOnly: Boolean = false
    val toPlayerId: Int
    val text: String

    constructor(toPlayerId: Int, text: String) {
        this.toPlayerId = toPlayerId
        this.text = text.take(MAX_LENGTH)
    }

    constructor(input: ByteArray, id: Long, @Suppress("UNUSED_PARAMETER") senderID: Int) {
        val buf = input.buffer()
        toPlayerId = buf.int
        text = buf.string.take(MAX_LENGTH)
        this.id = id
    }

    override fun serialize(): ByteArray {
        val bytes = text.encodeToByteArray()
        val buf = ByteBuffer.allocate(Int.SIZE_BYTES + Int.SIZE_BYTES + bytes.size)
        buf.putInt(toPlayerId)
        buf.putByteArray(bytes)
        return buf.array()
    }

    /** Адресовано ли сообщение игроку с этим id. */
    fun forMe(myId: Int) = toPlayerId == myId

    override fun toString() = "PrivateMessageTransmission(id=$id, to=$toPlayerId, text='$text')"

    companion object {
        /** Верхний предел длины (символов): как у [ClientMessageTransmission]. */
        const val MAX_LENGTH = 500
    }
}

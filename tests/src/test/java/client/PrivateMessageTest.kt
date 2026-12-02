package client

import mindustry.client.communication.*
import org.junit.jupiter.api.*

class PrivateMessageTest {

    @Test
    fun serializesAndParsesBack() {
        val t = PrivateMessageTransmission(42, "привет, как дела? [red]x")
        val back = PrivateMessageTransmission(t.serialize(), t.id, 7)
        Assertions.assertEquals(42, back.toPlayerId)
        Assertions.assertEquals("привет, как дела? [red]x", back.text)
        Assertions.assertEquals(t.id, back.id)
    }

    @Test
    fun onlyTheAddresseeAccepts() {
        val t = PrivateMessageTransmission(42, "x")
        Assertions.assertTrue(t.forMe(42))
        Assertions.assertFalse(t.forMe(43))
    }

    @Test
    fun overlongTextIsCut() {
        val t = PrivateMessageTransmission(1, "a".repeat(PrivateMessageTransmission.MAX_LENGTH + 300))
        Assertions.assertEquals(PrivateMessageTransmission.MAX_LENGTH, t.text.length)
        Assertions.assertEquals(PrivateMessageTransmission.MAX_LENGTH, PrivateMessageTransmission(t.serialize(), t.id, 0).text.length)
    }

    @Test
    fun travelsThroughTheRegisteredPacketPipeline() {
        val pool = mutableListOf<DummyCommunicationSystem>()
        val a = Packets.CommunicationClient(DummyCommunicationSystem(pool))
        val b = Packets.CommunicationClient(DummyCommunicationSystem(pool))
        var got: PrivateMessageTransmission? = null
        var from = -1
        b.addListener { t, sender -> if (t is PrivateMessageTransmission) { got = t; from = sender } }

        a.send(PrivateMessageTransmission(5, "длинное сообщение ".repeat(40)))
        repeat(200) { a.update(); b.update() }

        Assertions.assertNotNull(got, "тип зарегистрирован в Packets и собирается из нескольких пакетов")
        Assertions.assertEquals(5, got!!.toPlayerId)
        Assertions.assertEquals("длинное сообщение ".repeat(40).take(PrivateMessageTransmission.MAX_LENGTH), got!!.text)
        Assertions.assertEquals(a.communicationSystem.id, from)
    }
}

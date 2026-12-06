package sonkaextras.fd;

import arc.func.*;
import arc.struct.*;
import mindustry.client.claj.*;
import mindustry.net.*;
import mindustry.net.Net.*;
import mindustry.net.Packets.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import java.io.*;
import java.nio.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Исправления CLaJ, портированные из fk4b 1.7.39: разбор ссылки, кодирование команд ретранслятора и преамбула
 * {@link Net#connect(String, int, ByteBuffer, Runnable)}. Сам обмен с сервером CLaJ в тестах недоступен, поэтому
 * рассылка {@code ArcNetProvider.sendServer} проверена только сборкой (см. отчёт).
 */
public class ClajPortTest{
    static final String key = "CLaJ" + "a".repeat(42);

    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    // region разбор ссылки

    @Test
    void parsesAWellFormedLink(){
        ClajSupport.Link link = assertDoesNotThrow(() -> ClajSupport.parseLink(key + "#claj.example.org:9000"));
        assertEquals(key, link.key);
        assertEquals("claj.example.org", link.ip);
        assertEquals(9000, link.port);
    }

    @Test
    void whitespaceAroundTheLinkDoesNotShiftTheAddress(){
        //раньше адрес вырезался из НЕобрезанной строки: пробел в начале сдвигал его на символ
        ClajSupport.Link link = assertDoesNotThrow(() -> ClajSupport.parseLink("  " + key + "#1.2.3.4:6567 \n"));
        assertEquals("1.2.3.4", link.ip);
        assertEquals(6567, link.port);
    }

    @Test
    void rejectsBrokenLinks(){
        assertEquals("@client.claj.missingprefix", assertThrows(IOException.class, () -> ClajSupport.parseLink("XXXX" + "a".repeat(42) + "#1.2.3.4:1")).getMessage());
        assertEquals("@client.claj.wrongkeylength", assertThrows(IOException.class, () -> ClajSupport.parseLink("CLaJ" + "a".repeat(10) + "#1.2.3.4:1")).getMessage());
        assertEquals("@client.claj.colonnotfound", assertThrows(IOException.class, () -> ClajSupport.parseLink(key + "#1.2.3.4")).getMessage());
        for(String port : new String[]{"0", "65536", "70000", "-5", "abc", ""}){
            assertEquals("@client.claj.portnotfound", assertThrows(IOException.class, () -> ClajSupport.parseLink(key + "#1.2.3.4:" + port)).getMessage(), "порт «" + port + "»");
        }
    }

    // endregion

    // region команды ретранслятора

    @Test
    void commandsRoundTripThroughTheSerializer(){
        ClajSerializer serializer = new ClajSerializer();
        for(String command : new String[]{"new", "host" + key, "join" + key, "generate abc"}){
            ByteBuffer buffer = ByteBuffer.allocate(8192);
            ClajSerializer.Companion.writeCommand(buffer, command);
            buffer.flip();
            assertEquals(ClajSerializer.linkID, buffer.get(0), "первый байт - маркер команды");
            assertEquals(command, serializer.read(buffer));
            assertFalse(buffer.hasRemaining());
        }
    }

    @Test
    void stringsGoThroughWriteAsCommands(){
        ByteBuffer viaWrite = ByteBuffer.allocate(8192);
        new ClajSerializer().write(viaWrite, "new");
        ByteBuffer direct = ByteBuffer.allocate(8192);
        ClajSerializer.Companion.writeCommand(direct, "new");
        viaWrite.flip();
        direct.flip();
        assertEquals(direct, viaWrite);
    }

    // endregion

    // region преамбула Net.connect

    /** Провайдер-заглушка: запоминает всё, что клиент отправил по сети. */
    static class Recorder implements NetProvider{
        final Seq<Object> sent = new Seq<>();
        int connects, disconnects;

        @Override public void connectClient(String ip, int port, Runnable success){ connects++; }
        @Override public void sendClient(Object object, boolean reliable){ sent.add(object); }
        @Override public void disconnectClient(){ disconnects++; }
        @Override public void discoverServers(Cons<Host> callback, Runnable done){}
        @Override public void pingHost(String address, int port, Cons<Host> valid, Cons<Exception> failed){}
        @Override public void hostServer(int port){}
        @Override public Iterable<? extends NetConnection> getConnections(){ return new Seq<NetConnection>(); }
        @Override public void closeServer(){}
    }

    ByteBuffer preamble(String command){
        ByteBuffer buffer = ByteBuffer.allocate(256);
        ClajSerializer.Companion.writeCommand(buffer, command);
        buffer.flip();
        return buffer;
    }

    @Test
    void preambleGoesOutOnceRightAfterConnect(){
        Recorder provider = new Recorder();
        Net net = new Net(provider);
        ByteBuffer preamble = preamble("join" + key);

        net.connect("1.2.3.4", 6567, preamble, () -> {});
        assertEquals(1, provider.connects);
        assertTrue(provider.sent.isEmpty(), "до Connect от сервера ничего не отправляется");

        net.handleClientReceived(new Connect());
        assertEquals(1, provider.sent.size);
        assertSame(preamble, provider.sent.first());

        net.handleClientReceived(new Connect());
        assertEquals(1, provider.sent.size, "преамбула уходит один раз");
    }

    @Test
    void plainConnectSendsNoPreamble(){
        Recorder provider = new Recorder();
        Net net = new Net(provider);

        net.connect("1.2.3.4", 6567, () -> {});
        net.handleClientReceived(new Connect());

        assertEquals(1, provider.connects);
        assertTrue(provider.sent.isEmpty());
    }

    @Test
    void disconnectForgetsAnUnsentPreamble(){
        Recorder provider = new Recorder();
        Net net = new Net(provider);

        net.connect("1.2.3.4", 6567, preamble("join" + key), () -> {});
        net.disconnect();
        //новое подключение уже без преамбулы: старая команда не должна уйти на другой сервер
        net.connect("5.6.7.8", 6567, () -> {});
        net.handleClientReceived(new Connect());

        assertTrue(provider.sent.isEmpty());
    }

    // endregion
}

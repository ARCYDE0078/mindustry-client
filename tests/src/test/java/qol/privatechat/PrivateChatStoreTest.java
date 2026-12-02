package qol.privatechat;

import org.junit.jupiter.api.Test;
import qol.privatechat.PrivateChatStore.Chat;

import static org.junit.jupiter.api.Assertions.*;

/** Хранилище личных бесед: непрочитанные, открытая беседа, лимиты, порядок. Без движка и сети. */
public class PrivateChatStoreTest{
    private static final String A = PrivateChatStore.privateKey(7);
    private static final String E = PrivateChatStore.encryptedKey("12345");

    @Test
    void incomingToClosedChatCountsAsUnread(){
        PrivateChatStore s = new PrivateChatStore();
        s.add(A, "Вася", false, false, "привет", 100);
        s.add(A, "Вася", false, false, "ты тут?", 101);
        assertEquals(2, s.find(A).unread);
        assertEquals(2, s.totalUnread());
    }

    @Test
    void ownMessagesNeverCountAsUnread(){
        PrivateChatStore s = new PrivateChatStore();
        s.add(A, "Вася", false, true, "привет", 100);
        assertEquals(0, s.totalUnread());
    }

    @Test
    void activeChatReadsIncomingAtOnceAndOpeningClearsBacklog(){
        PrivateChatStore s = new PrivateChatStore();
        s.add(A, "Вася", false, false, "раз", 1);
        s.setActive(A);
        assertEquals(0, s.find(A).unread, "открытие беседы читает накопленное");
        s.add(A, "Вася", false, false, "два", 2);
        assertEquals(0, s.find(A).unread, "в открытую беседу входящие читаются сразу");
        s.add(E, "Петя", true, false, "три", 3);
        assertEquals(1, s.totalUnread(), "другая беседа копит непрочитанное");
        s.setActive(null);
        s.add(A, "Вася", false, false, "четыре", 4);
        assertEquals(1, s.find(A).unread);
    }

    @Test
    void historyIsCappedAndKeepsNewest(){
        PrivateChatStore s = new PrivateChatStore();
        for(int i = 0; i < PrivateChatStore.MAX_PER_CHAT + 25; i++) s.add(A, "Вася", false, false, "m" + i, i);
        Chat c = s.find(A);
        assertEquals(PrivateChatStore.MAX_PER_CHAT, c.msgs.size);
        assertEquals("m25", c.msgs.first().text);
        assertEquals("m" + (PrivateChatStore.MAX_PER_CHAT + 24), c.msgs.peek().text);
    }

    @Test
    void chatsAreSortedNewestFirstAndTitleFollowsRename(){
        PrivateChatStore s = new PrivateChatStore();
        s.add(A, "Вася", false, false, "a", 10);
        s.add(E, "Петя", true, false, "b", 20);
        assertEquals(E, s.sorted().first().key);
        s.add(A, "Вася2", false, false, "c", 30);
        assertEquals(A, s.sorted().first().key);
        assertEquals("Вася2", s.find(A).title, "ник сменился - заголовок обновился");
    }

    @Test
    void encryptedFlagIsFixedByFirstMessage(){
        PrivateChatStore s = new PrivateChatStore();
        s.add(E, "Петя", true, false, "секрет", 1);
        assertTrue(s.find(E).encrypted);
        assertFalse(s.add(A, "Вася", false, false, "x", 2) == null);
        assertFalse(s.find(A).encrypted);
    }

    @Test
    void chatCountIsCappedDroppingTheOldest(){
        PrivateChatStore s = new PrivateChatStore();
        for(int i = 0; i < PrivateChatStore.MAX_CHATS + 5; i++) s.add(PrivateChatStore.privateKey(i), "p" + i, false, false, "x", i);
        assertEquals(PrivateChatStore.MAX_CHATS, s.sorted().size);
        assertNull(s.find(PrivateChatStore.privateKey(0)), "самая давняя выброшена");
        assertNotNull(s.find(PrivateChatStore.privateKey(PrivateChatStore.MAX_CHATS + 4)));
    }

    @Test
    void listenersFireOnChangeAndClear(){
        PrivateChatStore s = new PrivateChatStore();
        int[] n = {0};
        Runnable r = () -> n[0]++;
        s.onChange(r);
        s.add(A, "Вася", false, false, "a", 1);
        s.markRead(A);
        int afterRead = n[0];
        assertTrue(afterRead >= 2);
        s.markRead(A);
        assertEquals(afterRead, n[0], "повторное «прочитано» ничего не меняет и не будит UI");
        s.clear(A);
        assertNull(s.find(A));
        s.removeListener(r);
        int before = n[0];
        s.add(E, "Петя", true, false, "b", 2);
        assertEquals(before, n[0], "снятый слушатель молчит");
    }

    @Test
    void snapshotIsACopy(){
        PrivateChatStore s = new PrivateChatStore();
        s.add(A, "Вася", false, false, "a", 1);
        var snap = s.snapshot(A);
        s.add(A, "Вася", false, false, "b", 2);
        assertEquals(1, snap.size);
        assertEquals(0, s.snapshot("нет такой").size);
    }
}

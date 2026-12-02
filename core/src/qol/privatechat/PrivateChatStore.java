package qol.privatechat;

import arc.struct.Seq;
import arc.util.Nullable;

/**
 * Хранилище переписок окна «Личные сообщения». Только память текущего запуска игры: тексты зашифрованных бесед на диск не пишутся
 * (иначе шифрование теряло бы смысл), а id игроков для адресных сообщений живут ровно один сервер.
 * <p>
 * Ключ беседы: {@code p:<id игрока>} - адресное (не шифрованное) сообщение, {@code e:<серийный номер сертификата>} - TLS-беседа.
 * Класс не знает ни про движок, ни про сеть: время приходит параметром, поэтому он целиком проверяется юнит-тестом.
 */
public final class PrivateChatStore{
    public static final int MAX_PER_CHAT = 300;
    public static final int MAX_CHATS = 60;

    public static final PrivateChatStore instance = new PrivateChatStore();

    public static final class Msg{
        public final boolean outgoing;
        public final String text;
        public final long time;

        Msg(boolean outgoing, String text, long time){
            this.outgoing = outgoing;
            this.text = text;
            this.time = time;
        }
    }

    public static final class Chat{
        public final String key;
        public final boolean encrypted;
        public String title;
        public final Seq<Msg> msgs = new Seq<>();
        public int unread;
        public long lastTime;

        Chat(String key, String title, boolean encrypted){
            this.key = key;
            this.title = title;
            this.encrypted = encrypted;
        }
    }

    private final Seq<Chat> chats = new Seq<>();
    private final Seq<Runnable> listeners = new Seq<>();
    /** Беседа, открытая в окне сейчас: входящие в неё сразу считаются прочитанными. */
    private @Nullable String activeKey;

    public static String privateKey(int playerId){
        return "p:" + playerId;
    }

    public static String encryptedKey(String serial){
        return "e:" + serial;
    }

    /** Подписка на любые изменения (новое сообщение, прочитано, очистка). */
    public synchronized void onChange(Runnable r){
        listeners.add(r);
    }

    public synchronized void removeListener(Runnable r){
        listeners.remove(r, true);
    }

    private synchronized void fire(){
        for(int i = 0; i < listeners.size; i++) listeners.get(i).run();
    }

    public synchronized @Nullable Chat find(String key){
        for(Chat c : chats) if(c.key.equals(key)) return c;
        return null;
    }

    /** Беседа по ключу; создаётся при первом обращении, заголовок обновляется (игрок мог сменить ник). */
    public synchronized Chat chat(String key, String title, boolean encrypted){
        Chat c = find(key);
        if(c == null){
            c = new Chat(key, title, encrypted);
            chats.add(c);
            //переполнение: выбрасываем самую давнюю по времени, но не ту, что только что создана
            if(chats.size > MAX_CHATS){
                Chat oldest = null;
                for(Chat x : chats) if(x != c && (oldest == null || x.lastTime < oldest.lastTime)) oldest = x;
                if(oldest != null) chats.remove(oldest, true);
            }
        }else if(title != null && !title.isEmpty()){
            c.title = title;
        }
        return c;
    }

    /** Добавляет сообщение. Входящее в неоткрытую беседу увеличивает счётчик непрочитанных. */
    public synchronized Msg add(String key, String title, boolean encrypted, boolean outgoing, String text, long time){
        Chat c = chat(key, title, encrypted);
        Msg m = new Msg(outgoing, text, time);
        c.msgs.add(m);
        while(c.msgs.size > MAX_PER_CHAT) c.msgs.remove(0);
        c.lastTime = time;
        if(!outgoing && !key.equals(activeKey)) c.unread++;
        fire();
        return m;
    }

    /** Копия сообщений беседы для UI (Seq не потокобезопасен, а пишут из сетевого потока). */
    public synchronized Seq<Msg> snapshot(String key){
        Chat c = find(key);
        return c == null ? new Seq<>() : new Seq<>(c.msgs);
    }

    /** Беседы, свежие сверху. */
    public synchronized Seq<Chat> sorted(){
        Seq<Chat> out = new Seq<>(chats);
        out.sort((a, b) -> Long.compare(b.lastTime, a.lastTime));
        return out;
    }

    public synchronized int totalUnread(){
        int n = 0;
        for(Chat c : chats) n += c.unread;
        return n;
    }

    public synchronized void markRead(String key){
        Chat c = find(key);
        if(c != null && c.unread != 0){
            c.unread = 0;
            fire();
        }
    }

    /** Окно открыло беседу (или закрылось, {@code null}). Открытая беседа читается сразу. */
    public synchronized void setActive(@Nullable String key){
        activeKey = key;
        if(key != null) markRead(key);
    }

    public @Nullable String active(){
        return activeKey;
    }

    public synchronized void clear(String key){
        Chat c = find(key);
        if(c != null){
            chats.remove(c, true);
            fire();
        }
    }

    public synchronized void clearAll(){
        chats.clear();
        fire();
    }
}

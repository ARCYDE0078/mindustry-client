package qol.privatechat;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Nullable;
import mindustry.client.PrivateChatBackend;
import mindustry.client.ui.TLSKeyDialog;
import mindustry.gen.Groups;
import mindustry.gen.Icon;
import mindustry.gen.Player;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import qol.privatechat.PrivateChatStore.Chat;
import qol.privatechat.PrivateChatStore.Msg;

import java.math.BigInteger;
import java.text.SimpleDateFormat;
import java.util.Date;

import static mindustry.Vars.player;

/**
 * Окно «Личные сообщения»: слева беседы (с непрочитанными), справа переписка и поле ввода.
 * Беседы двух видов (см. {@link PrivateChatStore}):
 * <ul>
 *   <li><b>личные</b> - адресные сообщения игроку по id ({@link PrivateChatBackend#sendPrivate}); НЕ шифруются;</li>
 *   <li><b>шифр</b> - TLS по доверенным сертификатам ({@link PrivateChatBackend#sendEncrypted}), тот же канал, что у {@code !e}.</li>
 * </ul>
 * На узком экране (телефон, портрет) показывается что-то одно: список или переписка с кнопкой «назад».
 */
public class PrivateChatDialog extends BaseDialog{
    private static final int MAX_LEN = 500;

    private final PrivateChatStore store = PrivateChatStore.instance;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm");
    /** Подписка на store: пересборка идёт в UI-потоке, а сообщения приходят и из сетевого. */
    private final Runnable changed = () -> Core.app.post(this::refresh);

    private @Nullable String current;
    private Table listTable, msgTable, statusBox;
    private ScrollPane msgPane;
    private TextField input;
    private Label statusLabel;
    private boolean narrow;
    private boolean stick = true;

    public PrivateChatDialog(){
        super("@qol.dm.title");
        addCloseButton();
        shown(() -> {
            store.removeListener(changed);
            store.onChange(changed);
            rebuild();
        });
        hidden(() -> {
            store.removeListener(changed);
            store.setActive(null);
        });
        onResize(() -> {
            if(isShown()) rebuild();
        });
    }

    private float totalWidth(){
        return Math.min(Core.graphics.getWidth() / Scl.scl() * 0.96f, 960f);
    }

    // ─────────────────────────────── раскладка ───────────────────────────────

    private void rebuild(){
        narrow = Core.graphics.getWidth() / Scl.scl() < 700f;
        cont.clear();
        float w = totalWidth();
        float h = Math.min(Core.graphics.getHeight() / Scl.scl() * 0.66f, 560f);

        if(narrow){
            if(current == null) cont.table(this::buildList).size(w, h);
            else cont.table(this::buildChat).size(w, h);
        }else{
            cont.table(this::buildList).size(250f, h).padRight(8f);
            cont.table(this::buildChat).size(w - 258f, h);
        }
        redraw();
    }

    private void buildList(Table t){
        t.top();
        listTable = new Table();
        listTable.top().left();
        t.pane(Styles.noBarPane, listTable).grow().get().setScrollingDisabled(true, false);
        t.row();
        t.table(b -> {
            b.defaults().height(44f).growX().pad(2f);
            b.button("@qol.dm.new.player", Icon.players, this::pickPlayer).row();
            b.button("@qol.dm.new.encrypted", Icon.lock, this::pickPeer).row();
            b.button("@qol.dm.keys", Icon.settings, () -> new TLSKeyDialog().show());
        }).growX().padTop(6f);
    }

    private void buildChat(Table t){
        t.top();
        if(current == null){
            t.add("@qol.dm.pick").wrap().width(380f).color(Color.lightGray).center();
            msgTable = null;
            return;
        }

        //шапка: назад (узкий экран), замок/открытый замок, имя, режим, очистка
        t.table(head -> {
            if(narrow){
                head.button(Icon.left, Styles.clearNonei, () -> {
                    current = null;
                    store.setActive(null);
                    rebuild();
                }).size(44f);
            }
            Chat c = store.find(current);
            boolean enc = c != null && c.encrypted;
            head.image(enc ? Icon.lock : Icon.lockOpen).size(26f).color(enc ? Color.valueOf("5fdc5f") : Color.valueOf("f0b040")).padLeft(4f).padRight(6f);
            head.table(n -> {
                n.left();
                n.label(() -> {
                    Chat cc = current == null ? null : store.find(current);
                    return cc == null ? "" : cc.title;
                }).left().ellipsis(true).growX().row();
                n.add(enc ? "@qol.dm.mode.encrypted" : "@qol.dm.mode.private").left().color(enc ? Color.valueOf("5fdc5f") : Color.valueOf("f0b040")).get().setFontScale(0.8f);
            }).growX();
            head.button(Icon.trash, Styles.clearNonei, () -> {
                if(current == null) return;
                String k = current;
                current = null;
                store.clear(k);
                rebuild();
            }).size(44f).tooltip("@qol.dm.clear");
        }).growX().padBottom(4f).row();

        msgTable = new Table();
        msgTable.top().left();
        msgPane = t.pane(Styles.noBarPane, msgTable).grow().get();
        msgPane.setScrollingDisabled(true, false);
        //автопрокрутка вниз - пока игрок сам не ушёл вверх читать историю
        msgPane.update(() -> {
            if(msgPane.getScrollY() < msgPane.getMaxY() - 8f * Scl.scl()) stick = false;
            else stick = true;
        });
        t.row();

        statusBox = new Table();
        statusLabel = new Label("");
        statusLabel.setWrap(true);
        statusLabel.setColor(Color.lightGray);
        statusBox.add(statusLabel).growX().left();
        t.add(statusBox).growX().padTop(4f).row();

        t.table(row -> {
            input = new TextField("");
            input.setMessageText(Core.bundle.get("qol.dm.input"));
            input.setMaxLength(MAX_LEN);
            input.keyDown(arc.input.KeyCode.enter, this::send);
            row.add(input).growX().height(46f);
            row.button(Icon.upload, Styles.defaulti, this::send).size(46f).padLeft(4f).disabled(b -> input.getText().trim().isEmpty());
        }).growX().padTop(4f);
    }

    // ─────────────────────────────── обновление ───────────────────────────────

    /** Перерисовка списка бесед и сообщений текущей. Поле ввода не трогается - в нём могут печатать. */
    private void refresh(){
        if(!isShown()) return;
        redraw();
    }

    /**
     * Сама перерисовка, без проверки {@link #isShown()}: из {@link #rebuild()} она зовётся внутри {@code shown}-колбэка,
     * когда окно ещё может не числиться показанным - с проверкой список бесед оставался пустым до первого нового сообщения.
     */
    private void redraw(){
        if(listTable == null) return;

        listTable.clear();
        Seq<Chat> chats = store.sorted();
        if(chats.isEmpty()){
            listTable.add("@qol.dm.empty").wrap().width(220f).color(Color.lightGray).pad(10f);
        }
        for(Chat c : chats){
            boolean sel = c.key.equals(current);
            listTable.button(b -> {
                b.left();
                b.image(c.encrypted ? Icon.lock : Icon.lockOpen).size(22f).color(c.encrypted ? Color.valueOf("5fdc5f") : Color.valueOf("f0b040")).padRight(6f);
                b.add(c.title).left().growX().ellipsis(true).width(150f);
                if(c.unread > 0) b.add("[accent]" + c.unread).padLeft(4f);
            }, Styles.togglet, () -> open(c.key)).growX().minHeight(44f).pad(2f).update(b -> b.setChecked(sel)).row();
        }

        if(msgTable != null && current != null){
            msgTable.clear();
            float w = narrow ? totalWidth() - 50f : totalWidth() - 330f;
            for(Msg m : store.snapshot(current)){
                String stamp = clock.format(new Date(m.time));
                msgTable.table(Styles.grayPanel, b -> {
                    b.left();
                    b.add("[lightgray]" + stamp + "[]  " + (m.outgoing ? "[accent]" + Core.bundle.get("qol.dm.me") : "[coral]" + titleOf(current)) + "[]").left().get().setFontScale(0.8f);
                    b.row();
                    Label l = b.add(m.text).left().growX().get();
                    l.setWrap(true);
                    l.setAlignment(Align.left);
                }).width(Math.max(120f, w)).padBottom(3f).left().row();
            }
            if(stick) msgPane.setScrollYForce(msgPane.getMaxY() + 100000f);
        }
    }

    private String titleOf(String key){
        Chat c = store.find(key);
        return c == null ? "" : c.title;
    }

    private void status(String bundleKey){
        Core.app.post(() -> {
            if(statusLabel != null) statusLabel.setText(bundleKey == null ? "" : Core.bundle.get(bundleKey));
        });
    }

    // ─────────────────────────────── действия ───────────────────────────────

    private void open(String key){
        current = key;
        stick = true;
        store.setActive(key);
        rebuild();
        if(input != null) Core.scene.setKeyboardFocus(input);
    }

    private void send(){
        if(current == null || input == null) return;
        String text = input.getText().trim();
        if(text.isEmpty()) return;
        Chat c = store.find(current);
        if(c == null) return;
        String key = current;
        boolean enc = c.encrypted;
        String title = c.title;

        input.setText("");
        status(null);
        stick = true;

        //не ушло - возвращаем текст в поле, чтобы не потерять
        Runnable fail = () -> Core.app.post(() -> {
            if(input != null && input.getText().isEmpty() && key.equals(current)) input.setText(text);
        });

        if(enc){
            BigInteger serial = new BigInteger(key.substring(2));
            PrivateChatBackend.sendEncrypted(serial, text, st -> {
                status("qol.dm.status." + st);
                if(st.equals("failed") || st.equals("handshake") || st.equals("nochannel")) fail.run();
            }, () -> Core.app.post(() -> {
                status(null);
                store.add(key, title, true, true, text, System.currentTimeMillis());
            }));
        }else{
            int id = Integer.parseInt(key.substring(2));
            Player p = Groups.player.getByID(id);
            if(p == null){
                status("qol.dm.status.gone");
                fail.run();
                return;
            }
            PrivateChatBackend.sendPrivate(id, text,
                () -> Core.app.post(() -> store.add(key, p.name, false, true, text, System.currentTimeMillis())),
                () -> {
                    status("qol.dm.status.nochannel");
                    fail.run();
                });
        }
    }

    /** Список игроков сервера: выбор адресата личного сообщения. */
    private void pickPlayer(){
        BaseDialog d = new BaseDialog("@qol.dm.new.player");
        d.addCloseButton();
        Table t = new Table();
        t.top();
        int n = 0;
        for(Player p : Groups.player){
            if(p == player) continue;
            n++;
            t.button(b -> {
                b.left();
                b.add(p.name).left().growX().ellipsis(true).width(260f);
                b.add("[lightgray]#" + p.id).padLeft(6f);
            }, Styles.defaultt, () -> {
                d.hide();
                //беседа создаётся лениво, при первом сообщении; здесь - только заготовка, чтобы её можно было открыть
                store.chat(PrivateChatStore.privateKey(p.id), p.name, false);
                open(PrivateChatStore.privateKey(p.id));
            }).growX().minHeight(48f).pad(2f).row();
        }
        if(n == 0) t.add("@qol.dm.noplayers").color(Color.lightGray).pad(12f);
        d.cont.pane(t).width(400f).maxHeight(420f).get().setScrollingDisabled(true, false);
        d.show();
    }

    /** Доверенные сертификаты: выбор собеседника для шифрованной беседы. */
    private void pickPeer(){
        BaseDialog d = new BaseDialog("@qol.dm.new.encrypted");
        d.addCloseButton();
        if(!PrivateChatBackend.hasIdentity()){
            d.cont.add("@qol.dm.noidentity").wrap().width(420f).color(Color.lightGray).row();
            d.cont.button("@qol.dm.keys", Icon.settings, () -> {
                d.hide();
                new TLSKeyDialog().show();
            }).size(260f, 54f).padTop(8f);
            d.show();
            return;
        }
        Table t = new Table();
        t.top();
        java.util.List<PrivateChatBackend.Peer> peers = PrivateChatBackend.peers();
        for(PrivateChatBackend.Peer peer : peers){
            t.button(b -> {
                b.left();
                b.image(Icon.lock).size(22f).color(Color.valueOf("5fdc5f")).padRight(6f);
                b.add(peer.getTitle()).left().growX().ellipsis(true).width(250f);
                if(PrivateChatBackend.connected(peer.serial)) b.add("[green]online").padLeft(6f);
            }, Styles.defaultt, () -> {
                d.hide();
                String key = PrivateChatStore.encryptedKey(peer.serial.toString());
                store.chat(key, peer.getTitle(), true);
                open(key);
            }).growX().minHeight(48f).pad(2f).row();
        }
        if(peers.isEmpty()) t.add("@qol.dm.nopeers").wrap().width(380f).color(Color.lightGray).pad(12f);
        d.cont.pane(t).width(420f).maxHeight(420f).get().setScrollingDisabled(true, false);
        d.cont.row();
        d.cont.button("@qol.dm.keys", Icon.settings, () -> {
            d.hide();
            new TLSKeyDialog().show();
        }).size(260f, 54f).padTop(8f);
        d.show();
    }
}

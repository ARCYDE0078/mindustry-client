package qol.modulepanel;

import arc.Core;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.fragments.ChatFragment;

import static mindustry.Vars.state;

/**
 * Свои кнопки-команды панели модулей: игрок сам задаёт подпись и текст, который кнопка «наберёт в чат» -
 * серверная команда ({@code /sync}), клиентская ({@code !go 10 10}) или обычное сообщение. Это закрывает всё, что
 * в других модах сделано кнопкой, дёргающей команду, без отдельного кода под каждую кнопку.
 * <p>
 * Хранение: одна настройка {@value #KEY}, запись на строку, поля через TAB: {@code id, подпись, текст}.
 * Текст идёт тем же путём, что ввод в чат ({@link ChatFragment#handleClientCommand}): клиентские команды
 * выполняются локально, остальное уходит на сервер с подписью.
 */
public final class CustomCommands{
    public static final String KEY = "qol-module-panel.cmds";
    public static final String GROUP = "qol.module-panel.group.cmds";

    /** Одна команда. {@code id} стабилен: именно он лежит в составе панели. */
    public static final class Cmd{
        public final String id;
        public String label, text;

        public Cmd(String id, String label, String text){
            this.id = id;
            this.label = label;
            this.text = text;
        }
    }

    static final Seq<Cmd> cmds = new Seq<>();

    private CustomCommands(){
    }

    /** Разбор настройки. Битые строки (меньше трёх полей, пустые id/текст) отбрасываются, повторы id - тоже. */
    public static Seq<Cmd> decode(@Nullable String raw){
        Seq<Cmd> out = new Seq<>();
        if(raw == null || raw.isEmpty()) return out;
        for(String line : raw.split("\n")){
            String[] f = line.split("\t", -1);
            if(f.length < 3) continue;
            String id = f[0].trim(), label = f[1].trim(), text = f[2].trim();
            if(id.isEmpty() || text.isEmpty()) continue;
            if(out.contains(c -> c.id.equals(id))) continue;
            out.add(new Cmd(id, label.isEmpty() ? text : label, text));
        }
        return out;
    }

    public static String encode(Seq<Cmd> list){
        StringBuilder sb = new StringBuilder();
        for(Cmd c : list){
            if(sb.length() > 0) sb.append('\n');
            sb.append(clean(c.id)).append('\t').append(clean(c.label)).append('\t').append(clean(c.text));
        }
        return sb.toString();
    }

    /** Разделители записи (TAB, перевод строки) в тексте заменяются пробелом - иначе сломают формат. */
    static String clean(String s){
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /** Загрузить из настроек и зарегистрировать кнопки. */
    static void init(){
        cmds.clear();
        cmds.addAll(decode(Core.settings.getString(KEY, "")));
        for(Cmd c : cmds) register(c);
    }

    private static void register(Cmd c){
        //подпись - готовый текст игрока, а не ключ бандла: ModuleAction.text() вернёт её как есть, если ключа с таким именем нет
        ModuleActions.action(GROUP, c.id, c.label, Icon.terminal, () -> state.isGame(), () -> run(c.id));
    }

    /** Текст берём из списка в момент клика: правка команды действует сразу, без перерегистрации замыканий. */
    static void run(String id){
        Cmd c = cmds.find(x -> x.id.equals(id));
        if(c == null || !state.isGame()) return;
        ChatFragment.handleClientCommand(c.text);
    }

    private static void save(){
        Core.settings.put(KEY, encode(cmds));
    }

    public static Seq<Cmd> list(){
        return cmds;
    }

    /** Добавляет (или правит, если {@code existing} не null) и сразу регистрирует/обновляет кнопку. */
    static void put(@Nullable Cmd existing, String label, String text){
        text = clean(text).trim();
        if(text.isEmpty()) return;
        label = clean(label).trim();
        if(label.isEmpty()) label = text;
        if(existing == null){
            Cmd c = new Cmd("cmd-" + Long.toString(System.currentTimeMillis(), 36) + cmds.size, label, text);
            cmds.add(c);
            register(c);
        }else{
            existing.label = label;
            existing.text = text;
            register(existing);
        }
        save();
    }

    static void remove(Cmd c){
        cmds.remove(c);
        ModuleActions.remove(c.id);
        save();
    }

    // ───────────────────────────── диалоги ─────────────────────────────

    /** Список своих команд: добавить, изменить, удалить. {@code onChange} - обновить открытый каталог. */
    public static void showDialog(@Nullable Runnable onChange){
        BaseDialog d = new BaseDialog("@qol.module-panel.cmds.title");
        d.addCloseButton();

        Table list = new Table();
        list.top().left();
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.clear();
            if(cmds.isEmpty()){
                list.add("@qol.module-panel.cmds.empty").wrap().width(440f).color(arc.graphics.Color.lightGray).pad(12f);
                return;
            }
            for(Cmd c : cmds){
                list.table(Styles.grayPanel, row -> {
                    row.left();
                    row.add(c.label).width(150f).wrap().left().padLeft(6f);
                    row.add(c.text).color(arc.graphics.Color.lightGray).width(190f).wrap().left().padLeft(6f);
                    row.button(Icon.pencil, Styles.clearNonei, () -> showEdit(c, () -> {
                        fill[0].run();
                        if(onChange != null) onChange.run();
                    })).size(40f);
                    row.button(Icon.trash, Styles.clearNonei, () -> {
                        remove(c);
                        fill[0].run();
                        if(onChange != null) onChange.run();
                    }).size(40f);
                }).growX().minHeight(46f).padBottom(3f).row();
            }
        };

        d.cont.pane(list).grow().width(540f).get().setScrollingDisabled(true, false);
        d.cont.row();
        d.cont.add("@qol.module-panel.cmds.hint").wrap().width(520f).color(arc.graphics.Color.lightGray).padTop(6f);

        d.buttons.button("@qol.module-panel.cmds.add", Icon.add, () -> showEdit(null, () -> {
            fill[0].run();
            if(onChange != null) onChange.run();
        })).size(220f, 54f);

        d.shown(fill[0]);
        d.show();
    }

    private static void showEdit(@Nullable Cmd c, Runnable done){
        BaseDialog d = new BaseDialog(c == null ? "@qol.module-panel.cmds.add" : "@qol.module-panel.cmds.edit");
        d.addCloseButton();
        TextField label = new TextField(c == null ? "" : c.label);
        label.setMessageText(Core.bundle.get("qol.module-panel.cmds.label"));
        label.setMaxLength(40);
        TextField text = new TextField(c == null ? "" : c.text);
        text.setMessageText(Core.bundle.get("qol.module-panel.cmds.text"));
        text.setMaxLength(300);

        d.cont.add("@qol.module-panel.cmds.label").left().row();
        d.cont.add(label).width(420f).padBottom(8f).row();
        d.cont.add("@qol.module-panel.cmds.text").left().row();
        d.cont.add(text).width(420f).row();

        d.buttons.button("@ok", Icon.ok, () -> {
            put(c, label.getText(), text.getText());
            done.run();
            d.hide();
        }).size(180f, 54f).disabled(b -> text.getText().trim().isEmpty());
        d.show();
    }
}

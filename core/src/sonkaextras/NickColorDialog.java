package sonkaextras;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.ImageButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.util.Strings;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import static mindustry.Vars.*;

/**
 * Выбор цвета ника: ЛЮБОЙ цвет (пикер с ползунками и hex-полем, плюс большая палитра {@link NickPalette}), который
 * ложится в имя цветовой меткой в квадратных скобках {@code [#rrggbb]Ник} и пишется в настройку "name" - как у поля ника
 * в {@link mindustry.ui.dialogs.JoinDialog} и {@link NameGradientDialog} (градиент - отдельный диалог, кнопка-переход тут же).
 * <p>
 * Вкладка «Цвет игрока» красит не текст имени, а {@code player.color} ({@code color-0}): этим цветом сервер рисует ник
 * в чате и маркер игрока. Принимается любой цвет, не только 16 ванильных.
 * <p>
 * Лимит имени ({@link mindustry.Vars#maxNameLength}, 40 БАЙТ utf-8) считается вместе с меткой в 9 байт - см. счётчик.
 */
public class NickColorDialog extends BaseDialog{
    private boolean playerTab;
    /** Ник без разметки. */
    private String base = "";
    /** Выбранный цвет в имени. */
    private final Color nameColor = new Color(Color.white);
    /** Цвет не задан - ник будет без метки. */
    private boolean noColor;

    private Table body;

    public NickColorDialog(){
        super("@client.nickcolor.title");
        addCloseButton();
        shown(this::setup);
        onResize(this::setup);

        buttons.button("@client.nickcolor.apply", Icon.ok, this::apply).disabled(b -> playerTab || built().isEmpty());
        buttons.button("@client.nickcolor.gradient", Icon.effect, () -> {
            hide();
            new NameGradientDialog().show();
        }).disabled(b -> playerTab);
    }

    /** Итоговое имя: метка цвета + ник (с экранированной «[»). Пустое, если ника нет. */
    String built(){
        return NickPalette.name(base, noColor ? null : nameColor);
    }

    int builtBytes(){
        return NickPalette.bytes(built());
    }

    private void setup(){
        String cur = Core.settings.getString("name", "");
        base = Strings.stripColors(cur);
        noColor = true;
        //уже стоящий цвет в начале имени подхватываем как стартовый: диалог можно открывать повторно
        if(cur.startsWith("[#") && cur.length() > 8 && cur.charAt(8) == ']'){
            try{
                nameColor.set(Color.valueOf(cur.substring(2, 8)));
                noColor = false;
            }catch(Exception ignored){
            }
        }

        cont.clear();
        //всё содержимое в одной вертикальной прокрутке: на маленьком экране/большом масштабе интерфейса диалог выше экрана,
        //и без неё палитра и подсказки обрезались бы
        Table root = new Table();
        root.defaults().pad(4f);

        root.table(t -> {
            t.defaults().pad(2f).height(46f);
            t.button("@client.nickcolor.tab.name", Styles.togglet, () -> {
                playerTab = false;
                fillBody();
            }).update(b -> b.setChecked(!playerTab)).width(210f);
            t.button("@client.nickcolor.tab.player", Styles.togglet, () -> {
                playerTab = true;
                fillBody();
            }).update(b -> b.setChecked(playerTab)).width(210f);
        }).row();

        body = root.table().growX().get();
        root.row();
        cont.pane(Styles.noBarPane, root).grow().get().setScrollingDisabled(true, false);
        fillBody();
    }

    private void fillBody(){
        body.clear();
        if(playerTab) fillPlayer(body);
        else fillName(body);
    }

    // ───────────────────────── вкладка «цвет в имени» ─────────────────────────

    private void fillName(Table t){
        t.defaults().pad(4f);

        t.table(r -> {
            r.add("@name").padRight(10f);
            r.field(base, text -> base = text).width(300f).maxTextLength(maxNameLength);
        }).row();

        //живое превью (Label сам рендерит [#hex]-разметку) и то же имя «как оно записано» - со скобками
        t.table(Tex.pane, p -> {
            p.label(() -> built().isEmpty() ? "" : built()).pad(8f).get().setFontScale(1.4f);
        }).minWidth(380f).row();
        t.label(() -> "[lightgray]" + built().replace("[", "[[")).row();

        t.table(c -> {
            ImageButton cur = c.button(Tex.whiteui, Styles.squarei, 34, () -> pick(nameColor)).size(54f).get();
            cur.update(() -> cur.getStyle().imageUpColor = noColor ? Color.darkGray : nameColor);

            TextField hex = c.field(NickPalette.hex(nameColor), v -> {
                v = v.replace("#", "").trim();
                if(v.length() != 6) return;
                try{
                    nameColor.set(Color.valueOf(v));
                    noColor = false;
                }catch(Exception ignored){
                }
            }).width(120f).padLeft(8f).maxTextLength(7).get();
            hex.update(() -> {
                //поле не перебиваем, пока в нём печатают
                if(!hex.hasKeyboard() && !hex.getText().equalsIgnoreCase(NickPalette.hex(nameColor))) hex.setText(NickPalette.hex(nameColor));
            });

            c.button("@client.nickcolor.any", Icon.pick, () -> pick(nameColor)).height(54f).padLeft(8f);
            c.button("@client.nickcolor.none", Icon.cancel, () -> noColor = true).height(54f).padLeft(4f);
        }).row();

        Table grid = new Table();
        Runnable[] redraw = new Runnable[1];
        redraw[0] = () -> NickPalette.grid(grid, noColor ? Color.clear : nameColor, c -> {
            nameColor.set(c);
            noColor = false;
            redraw[0].run();
        });
        redraw[0].run();
        t.add(grid).row();

        t.label(() -> {
            int bytes = builtBytes();
            return (bytes > maxNameLength ? "[scarlet]" : "[lightgray]") + Core.bundle.format("client.namegradient.bytes", bytes, maxNameLength)
                + (bytes > maxNameLength ? "\n" + Core.bundle.get("client.namegradient.toolong") : "");
        }).width(420f).get().setWrap(true);
        t.row();
        t.add("@client.nickcolor.joinhint").width(420f).wrap().color(Color.lightGray);
    }

    /** Пикер любого цвета (ползунки HSV + hex): результат сразу ложится в {@link #nameColor}. */
    private void pick(Color start){
        ui.picker.show(start, false, c -> {
            nameColor.set(c);
            noColor = false;
            fillBody();
        });
    }

    private void apply(){
        String name = built();
        if(name.isEmpty()) return;
        if(player != null) player.name(name);
        Core.settings.put("name", name);
        hide();
    }

    // ───────────────────────── вкладка «цвет игрока» ─────────────────────────

    private void fillPlayer(Table t){
        t.defaults().pad(4f);
        t.add("@client.nickcolor.playerhint").width(420f).wrap().color(Color.lightGray).row();

        Table grid = new Table();
        Runnable[] redraw = new Runnable[1];
        redraw[0] = () -> NickPalette.grid(grid, player.color(), c -> {
            applyPlayerColor(c);
            redraw[0].run();
        });
        redraw[0].run();
        t.add(grid).row();

        t.table(r -> {
            ImageButton cur = r.button(Tex.whiteui, Styles.squarei, 34, () -> pickPlayer(redraw[0])).size(54f).get();
            cur.update(() -> cur.getStyle().imageUpColor = player.color());
            r.button("@client.nickcolor.any", Icon.pick, () -> pickPlayer(redraw[0])).height(54f).padLeft(8f);
        });
    }

    private void pickPlayer(Runnable after){
        ui.picker.show(player.color(), false, c -> {
            applyPlayerColor(c);
            after.run();
        });
    }

    /** То же, что делает кнопка цвета в JoinDialog: игроку и в настройку. */
    static void applyPlayerColor(Color c){
        //альфа всегда 1: сервер рисует цвет игрока как есть, прозрачный дал бы невидимый ник
        player.color().set(c).a(1f);
        Core.settings.put("color-0", player.color().rgba8888());
    }
}

package qol.modulepanel;

import arc.Core;
import arc.func.Cons;
import arc.graphics.Color;
import arc.scene.style.Drawable;
import arc.scene.ui.Button;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.ui.Slider;
import arc.scene.ui.TextButton;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.OrderedMap;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import static mindustry.Vars.ui;

/**
 * Три диалога панели модулей: редактор состава ({@link #showEditor}), каталог доступных кнопок
 * ({@link #showCatalog}) и выбор иконки ({@link #showIconPicker}). Все правки сразу сохраняются и
 * перерисовывают панель - кнопки «применить» нет.
 */
public final class ModulePanelDialogs{
    /** Ширина средней колонки строки редактора: подпись переносится по ней, остальное (иконка и 3 кнопки) фиксировано. */
    private static final float MID_W = 250f;

    private ModulePanelDialogs(){
    }

    /** Редактор: колонки/размер, список кнопок панели (иконка, подпись, порядок, удаление) и переход в каталог. */
    public static void showEditor(ModulePanelWindow win){
        BaseDialog d = new BaseDialog("@qol.module-panel.edit.title");
        d.addCloseButton();

        Table list = new Table();
        list.top().left();
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.clear();
            if(win.items.isEmpty()){
                list.add("@qol.module-panel.empty").wrap().width(420f).color(Color.lightGray).pad(12f);
                return;
            }
            for(int i = 0; i < win.items.size; i++){
                list.add(itemRow(win, i, fill[0])).growX().padBottom(4f).row();
            }
        };

        Table sliders = new Table();
        sliderRow(sliders, "@qol.module-panel.cols", ModulePanelWindow.COLS_KEY, ModulePanelWindow.COLS_DEF,
            ModulePanelWindow.COLS_MIN, ModulePanelWindow.COLS_MAX, win);
        sliderRow(sliders, "@qol.module-panel.size", ModulePanelWindow.SIZE_KEY, ModulePanelWindow.SIZE_DEF,
            ModulePanelWindow.SIZE_MIN, ModulePanelWindow.SIZE_MAX, win);

        d.cont.add(sliders).growX().padBottom(8f).row();
        //горизонтальной прокрутки нет: ширину строк держат фиксированные ячейки (иначе подпись не переносится, а кнопки уезжают вправо)
        d.cont.pane(list).grow().width(520f).get().setScrollingDisabled(true, false);
        d.cont.row();

        d.buttons.button("@qol.module-panel.add", Icon.add, () -> showCatalog(win, fill[0])).size(220f, 54f);

        d.shown(fill[0]);
        d.show();
    }

    private static void sliderRow(Table t, String labelKey, String key, int def, int min, int max, ModulePanelWindow win){
        int start = Math.max(min, Math.min(max, qol.core.SafeSettings.getInt(key, def)));
        Label value = new Label(String.valueOf(start));
        Slider s = new Slider(min, max, 1f, false);
        s.setValue(start);
        s.moved(v -> {
            int iv = (int)v;
            Core.settings.put(key, iv);
            value.setText(String.valueOf(iv));
            win.rebuild();
        });
        t.add(labelKey).left().padRight(10f);
        t.add(s).width(220f);
        t.add(value).width(40f).padLeft(8f);
        t.row();
    }

    private static Table itemRow(ModulePanelWindow win, int index, Runnable refresh){
        PanelConfig.Item it = win.items.get(index);
        ModuleAction a = ModuleActions.find(it.id);

        Table row = new Table(Styles.black3);
        row.margin(4f);

        ImageButton iconBtn = row.button(ModulePanelWindow.iconFor(it, a), Styles.squarei, 36f, () ->
            showIconPicker(a, spec -> {
                it.icon = spec;
                win.commit();
                refresh.run();
            })).size(56f).padRight(6f).get();
        iconBtn.addListener(new Tooltip(t -> t.background(Styles.black6).margin(4f).add("@qol.module-panel.pick-icon")));

        row.table(c -> {
            c.left();
            c.add(a != null ? a.title() : Core.bundle.format("qol.module-panel.missing", it.id))
                .left().width(MID_W).wrap().color(a != null ? Color.lightGray : Color.scarlet).row();
            c.field(it.label, v -> {
                it.label = PanelConfig.clean(v);
                win.commit();
            }).width(MID_W).height(34f).get().setMessageText(Core.bundle.get("qol.module-panel.label.hint"));
        }).width(MID_W).pad(2f);

        row.button(Icon.up, Styles.cleari, () -> {
            if(index > 0){
                win.items.swap(index, index - 1);
                win.commit();
                refresh.run();
            }
        }).size(40f).disabled(b -> index == 0);
        row.button(Icon.down, Styles.cleari, () -> {
            if(index < win.items.size - 1){
                win.items.swap(index, index + 1);
                win.commit();
                refresh.run();
            }
        }).size(40f).disabled(b -> index == win.items.size - 1);
        row.button(Icon.trash, Styles.cleari, () -> {
            win.items.remove(index);
            win.commit();
            refresh.run();
        }).size(40f);
        return row;
    }

    /**
     * Каталог всех зарегистрированных кнопок по разделам (откуда кнопка родом): клик по строке кладёт кнопку на
     * панель или снимает. Диалог не закрывается сам - можно отметить сразу несколько.
     *
     * @param onChange что вызвать после правки (обновить список в открытом редакторе), может быть null
     */
    public static void showCatalog(ModulePanelWindow win, @Nullable Runnable onChange){
        BaseDialog d = new BaseDialog("@qol.module-panel.catalog.title");
        d.addCloseButton();

        String[] query = {""};
        Table list = new Table();
        list.top().left();

        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.clear();
            //разделы в порядке первой регистрации; действия одного раздела могут регистрироваться вразнобой
            OrderedMap<String, Seq<ModuleAction>> groups = new OrderedMap<>();
            String q = query[0].toLowerCase();
            for(ModuleAction a : ModuleActions.list()){
                if(!q.isEmpty() && !a.title().toLowerCase().contains(q) && !a.groupTitle().toLowerCase().contains(q)) continue;
                groups.get(a.groupTitle(), Seq::new).add(a);
            }
            if(groups.isEmpty()){
                list.add("@qol.module-panel.catalog.none").color(Color.lightGray).pad(12f);
                return;
            }
            for(var g : groups){
                list.add(g.key).color(Color.gold).left().padTop(10f).padBottom(2f).row();
                list.image().color(Color.gold).growX().height(2f).padBottom(4f).row();
                for(ModuleAction a : g.value){
                    //подписи - длинные подсказки окон, переносятся на 2-3 строки: высота растёт по содержимому, а не фиксирована
                    list.add(catalogRow(win, a, onChange)).growX().minHeight(46f).padBottom(2f).row();
                }
            }
        };

        d.cont.table(t -> {
            t.image(Icon.zoom).padRight(6f);
            t.field("", v -> {
                query[0] = v;
                fill[0].run();
            }).growX().get().setMessageText(Core.bundle.get("qol.module-panel.search"));
        }).growX().width(520f).padBottom(6f).row();
        //горизонтальной прокрутки нет: ширину строк держат фиксированные ячейки (иначе подпись не переносится, а кнопки уезжают вправо)
        d.cont.pane(list).grow().width(520f).get().setScrollingDisabled(true, false);
        d.cont.row();

        //свои кнопки-команды: добавленные тут сразу появляются в списке каталога
        d.buttons.button("@qol.module-panel.cmds.title", Icon.terminal, () -> CustomCommands.showDialog(fill[0])).size(220f, 54f);

        d.shown(fill[0]);
        d.show();
    }

    private static Button catalogRow(ModulePanelWindow win, ModuleAction a, @Nullable Runnable onChange){
        String id = a.id;
        Button b = new Button(Styles.flatTogglet);
        b.left();
        b.image(a.icon).size(32f).padLeft(4f).padRight(10f);
        b.add(a.title()).left().width(340f).wrap();
        b.label(() -> win.items.contains(i -> i.id.equals(id)) ? CHECK : "").color(Color.green).padRight(8f);
        b.update(() -> b.setChecked(win.items.contains(i -> i.id.equals(id))));
        b.clicked(() -> {
            int at = win.items.indexOf(i -> i.id.equals(id));
            if(at >= 0) win.items.remove(at);
            else win.items.add(new PanelConfig.Item(id, "", ""));
            win.commit();
            if(onChange != null) onChange.run();
        });
        return b;
    }

    private static final String CHECK = String.valueOf(mindustry.gen.Iconc.ok);

    /**
     * Выбор иконки: вкладки по видам ({@link IconSpec#KINDS}), поиск по имени, первая клетка - «как у действия».
     *
     * @param a действие, чья иконка выбирается (для клетки «по умолчанию»), может быть null
     */
    public static void showIconPicker(@Nullable ModuleAction a, Cons<String> picked){
        BaseDialog d = new BaseDialog("@qol.module-panel.icons.title");
        d.addCloseButton();

        String[] kind = {IconSpec.UI};
        String[] query = {""};
        Table grid = new Table();
        grid.top().left();

        //страница блоков - сотни кнопок: список вида берём один раз на вкладку
        Seq<IconSpec.Entry>[] cache = new Seq[1];
        String[] cachedKind = {null};

        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            grid.clear();
            if(!kind[0].equals(cachedKind[0])){
                cache[0] = IconSpec.entries(kind[0]);
                cachedKind[0] = kind[0];
            }
            int cols = Math.max(5, Math.min(16, (int)((Core.graphics.getWidth() / Scl.scl(1f) - 160f) / 56f)));
            String q = query[0].toLowerCase();
            int n = 0;
            for(IconSpec.Entry e : cache[0]){
                if(!q.isEmpty() && !e.name.toLowerCase().contains(q)) continue;
                ImageButton ib = new ImageButton(e.icon, Styles.squarei);
                ib.resizeImage(32f);
                ib.clicked(() -> {
                    picked.get(e.spec);
                    d.hide();
                });
                ib.addListener(new Tooltip(t -> t.background(Styles.black6).margin(4f).add(e.name)));
                grid.add(ib).size(52f).pad(2f);
                if(++n % cols == 0) grid.row();
            }
            if(n == 0) grid.add("@qol.module-panel.catalog.none").color(Color.lightGray).pad(12f);
        };

        d.cont.table(tabs -> {
            for(String k : IconSpec.KINDS){
                TextButton tb = tabs.button("@qol.module-panel.icons." + k, Styles.flatTogglet, () -> {
                    kind[0] = k;
                    fill[0].run();
                }).height(40f).minWidth(96f).get();
                tb.update(() -> tb.setChecked(kind[0].equals(k)));
            }
        }).padBottom(6f).row();

        d.cont.table(t -> {
            t.image(Icon.zoom).padRight(6f);
            t.field("", v -> {
                query[0] = v;
                fill[0].run();
            }).growX().get().setMessageText(Core.bundle.get("qol.module-panel.search"));
            Drawable def = a != null ? a.icon : Icon.cancel;
            t.button("@qol.module-panel.icons.default", def, Styles.flatt, 28f, () -> {
                picked.get("");
                d.hide();
            }).height(40f).padLeft(8f);
        }).growX().padBottom(6f).row();

        d.cont.pane(grid).grow().row();

        d.shown(fill[0]);
        d.show();
    }
}

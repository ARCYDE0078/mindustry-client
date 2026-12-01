package qol.modulepanel;

import arc.Core;
import arc.graphics.Color;
import arc.scene.style.Drawable;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Tooltip;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import mindustry.gen.Icon;
import mindustry.ui.Styles;
import qol.core.SafeSettings;
import qol.ui.QolWindow;
import sonkaextras.UiStyle;

import static arc.Core.graphics;
import static mindustry.Vars.state;
import static mindustry.Vars.ui;

/**
 * Единая панель модулей: одно плавающее окно с теми кнопками из окон остальных модулей (Control Helper,
 * быстрые переключатели, Bridge To Core, Hub...), которые игрок сам выбрал в каталоге {@link ModulePanelDialogs}.
 * Каждой кнопке можно задать свою иконку (значок интерфейса, блок, предмет, жидкость, юнит) и подпись,
 * кнопки переставляются и убираются; число колонок и размер кнопок - в том же диалоге.
 * <p>
 * Кнопка на панели не владеет ничем: на каждый кадр/клик она ищет свой {@link ModuleAction} в реестре по
 * {@code id}. Поэтому действие, чей мод ещё не поднялся (или самоотключился), даёт серую кнопку, а запись в
 * настройках остаётся и оживает сама - а когда в реестре появляется новый id (Hub строится уже после панели),
 * {@link #act} пересобирает кнопки.
 */
public class ModulePanelWindow extends QolWindow{
    public static final String ITEMS_KEY = "qol-module-panel.items";
    public static final String COLS_KEY = "qol-module-panel.cols";
    public static final String SIZE_KEY = "qol-module-panel.size";
    public static final int COLS_DEF = 4, COLS_MIN = 1, COLS_MAX = 12;
    public static final int SIZE_DEF = 42, SIZE_MIN = 24, SIZE_MAX = 72;

    public Seq<PanelConfig.Item> items = new Seq<>();
    int builtVersion = -1;

    public ModulePanelWindow(){
        super("module-panel", "qol.feature.module-panel.title");
        visible(() -> state.isGame() && ui.hudfrag.shown);
        items = PanelConfig.decode(SafeSettings.getString(ITEMS_KEY, ""));
        rebuild();
    }

    @Override
    protected float defaultX(){
        return 480f;
    }

    @Override
    protected float defaultY(){
        return graphics.getHeight() - 260f;
    }

    @Override
    public void act(float delta){
        super.act(delta);
        if(builtVersion != ModuleActions.version) rebuild();
    }

    /** Перечитывает состав из настроек и перерисовывает. */
    public void reload(){
        items = PanelConfig.decode(SafeSettings.getString(ITEMS_KEY, ""));
        rebuild();
    }

    /** Сохраняет текущий состав и перерисовывает. */
    public void commit(){
        SafeSettings.putString(ITEMS_KEY, PanelConfig.encode(items));
        rebuild();
    }

    public static int cols(){
        return Math.max(COLS_MIN, Math.min(COLS_MAX, SafeSettings.getInt(COLS_KEY, COLS_DEF)));
    }

    public static int buttonSize(){
        return Math.max(SIZE_MIN, Math.min(SIZE_MAX, SafeSettings.getInt(SIZE_KEY, SIZE_DEF)));
    }

    @Override
    protected void setupTitleButtons(Table extras){
        extras.defaults().size(UiStyle.TITLE_BUTTON_SIZE).pad(2f);
        extras.button(Icon.add, UiStyle.titleButton(), () -> ModulePanelDialogs.showCatalog(this, null))
            .get().addListener(new Tooltip(t -> t.background(null).add("@qol.module-panel.add")));
        extras.button(Icon.edit, UiStyle.titleButton(), () -> ModulePanelDialogs.showEditor(this))
            .get().addListener(new Tooltip(t -> t.background(null).add("@qol.module-panel.edit")));
    }

    @Override
    protected void setupCont(Table cont){
        builtVersion = ModuleActions.version;
        cont.margin(UiStyle.PANEL_MARGIN);

        if(items.isEmpty()){
            cont.add("@qol.module-panel.empty").wrap().width(200f).color(Color.lightGray).pad(6f);
            return;
        }

        int cols = cols();
        float size = buttonSize();
        cont.defaults().size(size).pad(2f);
        int n = 0;
        for(PanelConfig.Item it : items){
            cont.add(makeButton(it, size));
            if(++n % cols == 0) cont.row();
        }
    }

    ImageButton makeButton(PanelConfig.Item it, float size){
        String id = it.id;
        ModuleAction first = ModuleActions.find(id);
        Drawable icon = iconFor(it, first);
        ImageButton btn = new ImageButton(icon, first != null && first.isToggle() ? Styles.squareTogglei : Styles.squarei);
        btn.resizeImage(Math.max(16f, size - 10f));
        btn.clicked(() -> {
            ModuleAction a = ModuleActions.find(id);
            if(a != null && a.isAvailable()) a.run.run();
        });
        //см. ControlHelperWindow.addToggleButton: состояние рисуется из update(), а не из обработчика клика -
        //иначе второй setChecked спорит с собственным переключением кнопки
        btn.update(() -> {
            ModuleAction a = ModuleActions.find(id);
            btn.setChecked(a != null && a.checked != null && a.checked.get());
        });
        btn.setDisabled(() -> {
            ModuleAction a = ModuleActions.find(id);
            return a == null || !a.isAvailable();
        });
        btn.addListener(new Tooltip(t -> t.background(Styles.black6).margin(4f).label(() -> {
            if(!it.label.isEmpty()) return it.label;
            ModuleAction a = ModuleActions.find(id);
            return a != null ? a.title() : Core.bundle.format("qol.module-panel.missing", id);
        })));
        return btn;
    }

    /** Своя иконка, иначе иконка действия, иначе «крестик» для действия, которого сейчас нет в реестре. */
    static Drawable iconFor(PanelConfig.Item it, ModuleAction a){
        Drawable d = IconSpec.resolve(it.icon);
        if(d != null) return d;
        return a != null ? a.icon : Icon.cancel;
    }
}

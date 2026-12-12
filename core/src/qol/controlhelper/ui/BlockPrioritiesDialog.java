package qol.controlhelper.ui;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.Label;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import arc.util.Scaling;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.type.Category;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.Block;
import qol.controlhelper.core.BlockPriorities;

import static mindustry.Vars.content;
import static mindustry.Vars.state;
import static mindustry.Vars.ui;

/**
 * Окно приоритетов стройки по блокам ({@link BlockPriorities}): блоки по категориям в порядке меню стройки, у каждого
 * кнопки 1..5. Только нажатия, без правой кнопки и наведения - чтобы работало и на телефоне. В игре показывает блоки,
 * которые можно строить на этой карте; из главного меню - все.
 */
public class BlockPrioritiesDialog extends BaseDialog{
    static BlockPrioritiesDialog instance;

    static final float ROW_WIDTH = 470f, BUTTON = 42f;

    String search = "";
    boolean onlyChanged;
    Table list;

    public static void open(){
        if(instance == null) instance = new BlockPrioritiesDialog();
        instance.show();
    }

    BlockPrioritiesDialog(){
        super("@qol.planprio.title");
        addCloseButton();
        buttons.button("@qol.planprio.reset", Icon.refresh, () -> ui.showConfirm("@qol.planprio.reset", "@qol.planprio.reset.confirm", () -> {
            BlockPriorities.resetAll();
            rebuildList();
        })).size(250f, 64f);
        shown(this::rebuild);
        onResize(this::rebuild);
    }

    void rebuild(){
        cont.clear();
        float width = Math.min(Core.graphics.getWidth() / Scl.scl(1f) - 40f, columns() * ROW_WIDTH);

        cont.add("@qol.planprio.hint").wrap().width(width).left().padBottom(6f).row();

        cont.table(top -> {
            top.left();
            top.image(Icon.zoom).size(28f).padRight(6f);
            top.field(search, text -> {
                search = text;
                rebuildList();
            }).growX().get().setMessageText(Core.bundle.get("qol.planprio.search"));
            //на узком экране (телефон) галка со счётчиком - второй строкой, иначе поле поиска сжимается в ноль
            boolean narrow = width < 700f;
            if(narrow) top.row();
            top.table(t -> {
                t.left();
                t.check("@qol.planprio.only-changed", onlyChanged, v -> {
                    onlyChanged = v;
                    rebuildList();
                });
                Label count = t.add("").padLeft(12f).get();
                count.update(() -> count.setText(Core.bundle.format("qol.planprio.count", BlockPriorities.customCount())));
            }).colspan(narrow ? 2 : 1).left().padLeft(narrow ? 0f : 12f).padTop(narrow ? 6f : 0f);
        }).width(width).padBottom(6f).row();

        list = new Table();
        list.top().left();
        cont.pane(list).width(width).growY().get().setScrollingDisabled(true, false);
        rebuildList();
    }

    int columns(){
        return Math.max(1, Math.min(4, (int)((Core.graphics.getWidth() / Scl.scl(1f) - 40f) / ROW_WIDTH)));
    }

    void rebuildList(){
        if(list == null) return;
        list.clear();
        int cols = columns();
        String filter = search.trim().toLowerCase();
        int shown = 0;
        for(Category category : Category.all){
            int inCategory = 0;
            for(Block block : content.blocks()){
                if(block.category != category || !listed(block) || !matches(block, filter)) continue;
                if(onlyChanged && BlockPriorities.get(block) == BlockPriorities.NORMAL) continue;
                if(inCategory == 0){
                    list.table(h -> {
                        h.left();
                        h.image(ui.getIcon(category.name())).size(24f).color(Pal.accent).padRight(6f);
                        h.add(Core.bundle.get("eui.category." + category.name(), category.name())).color(Pal.accent);
                    }).colspan(cols).left().padTop(shown > 0 ? 12f : 0f).padBottom(4f).row();
                }
                list.add(row(block)).width(ROW_WIDTH).left();
                inCategory++;
                shown++;
                if(inCategory % cols == 0) list.row();
            }
            if(inCategory % cols != 0) list.row();
        }
        if(shown == 0) list.add("@qol.planprio.empty").pad(12f);
    }

    Table row(Block block){
        Table row = new Table();
        row.left();
        row.image(block.uiIcon).size(32f).scaling(Scaling.fit).padRight(8f);
        Label name = row.add(block.localizedName).width(ROW_WIDTH - 32f - 8f - 5 * (BUTTON + 2f) - 16f).left().get();
        name.setEllipsis(true);
        name.setAlignment(Align.left);
        name.update(() -> name.setColor(BlockPriorities.get(block) == BlockPriorities.NORMAL ? Color.white : Pal.accent));
        for(int p = BlockPriorities.HIGHEST; p <= BlockPriorities.LOWEST; p++){
            int priority = p;
            //тот же приём, что в ControlHelperWindow: клик меняет настройку, а нажатость кнопки каждый кадр берётся из неё
            TextButton button = row.button(String.valueOf(p), Styles.flatTogglet, () -> BlockPriorities.set(block, priority))
                .size(BUTTON).pad(1f).get();
            button.update(() -> button.setChecked(BlockPriorities.get(block) == priority));
        }
        return row;
    }

    /** То, что вообще бывает в меню стройки; в игре - ещё и разрешено на этой карте. */
    static boolean listed(Block block){
        if(!block.canBeBuilt() || block.uiIcon == null || !block.uiIcon.found()) return false;
        if(state.isGame()) return block.environmentBuildable() && !block.isHidden();
        return true;
    }

    static boolean matches(Block block, String filter){
        return filter.isEmpty() || block.localizedName.toLowerCase().contains(filter) || block.name.toLowerCase().contains(filter);
    }
}

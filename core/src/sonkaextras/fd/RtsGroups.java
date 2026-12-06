package sonkaextras.fd;

import arc.*;
import arc.graphics.*;
import arc.input.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import arc.struct.*;
import mindustry.game.EventType.*;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.input.*;
import mindustry.ui.*;
import mindustry.world.*;
import mindustry.world.blocks.units.*;

import static mindustry.Vars.*;

/**
 * Фильтры выделения в режиме команд: целые/раненые, атака/помощь, воздух/земля/море и кнопка «Фабрики». ЛКМ по фильтру
 * выбирает ВСЕХ подходящих своих юнитов, ПКМ - снимает подходящих с текущего выделения. Меняется только локальное
 * выделение (приказы всё равно уходят обычным путём). Порт {@code RtsGroups} из клиента fk4b (ветка FD).
 * <p>
 * Отличия от оригинала: ключи {@code sonka-rts*}, логика выбора вынесена в чистые функции ({@link #pick}, {@link #match},
 * {@link #production}) без UI - их проверяет тест на настоящем движке; тосты не падают, если интерфейса нет.
 */
public final class RtsGroups{
    public static final String key = "sonka-rtsgroups", woundKey = "sonka-rtswound";
    public static final int DEF_WOUND = 50;

    public enum Kind{
        high, low, offense, support, flying, ground, naval
    }

    private RtsGroups(){
    }

    /** {@code false} - прежняя ванильная панель команд без фильтров (кнопка «Старый вид» переключает это же). */
    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    /** Порог «раненый»: доля здоровья, ниже которой юнит считается раненым. Нулевой/битый порог = 50%. */
    static float wound(){
        float w = Core.settings.getInt(woundKey, DEF_WOUND) / 100f;
        return w <= 0f ? 0.5f : w;
    }

    /** Фабрики, переключатель вида, подсказка про цвета, затем (если включено) ряд фильтров. */
    public static void toolbar(Table table){
        table.table(row -> {
            row.left();
            TextButton factories = new TextButton(Core.bundle.get("client.sonka.rts.factories"), Styles.flatBordert);
            factories.clicked(KeyCode.mouseLeft, RtsGroups::selectFactories);
            factories.clicked(KeyCode.mouseRight, RtsGroups::clearFactories);
            row.add(factories).height(28f).pad(1f).tooltip(Core.bundle.get("client.sonka.rts.factories.tip"));

            boolean classic = !enabled();
            TextButton view = new TextButton(Core.bundle.get(classic ? "client.sonka.rts.filters" : "client.sonka.rts.classic"), Styles.flatBordert);
            view.clicked(() -> {
                Core.settings.put(key, classic);
                changed();
            });
            row.add(view).height(28f).pad(1f).tooltip(Core.bundle.get(classic ? "client.sonka.rts.filters.tip" : "client.sonka.rts.classic.tip"));
        }).left().padBottom(2f).row();

        if(enabled()) buttons(table);

        Label hint = table.add(Core.bundle.get("client.sonka.rts.colors")).left().growX().get();
        hint.setWrap(true);
        hint.setFontScale(0.72f);
        hint.setColor(Color.lightGray);
        table.row();
    }

    public static void buttons(Table table){
        table.table(row -> {
            row.left();
            for(Kind kind : Kind.values()) btn(row, "client.sonka.rts." + kind.name(), kind);
        }).left().padBottom(4f).row();
    }

    private static void btn(Table table, String bundleKey, Kind kind){
        TextButton button = new TextButton(Core.bundle.get(bundleKey), Styles.flatBordert);
        button.clicked(KeyCode.mouseLeft, () -> apply(kind, false));
        button.clicked(KeyCode.mouseRight, () -> apply(kind, true));
        table.add(button).size(50f, 28f).pad(1f);
    }

    /** Список для выбранных зданий (когда выделены не юниты, а фабрики): иконка блока и сколько их. */
    public static void fillBuildings(Table table){
        Table list = new Table();
        list.left();
        ObjectIntMap<Block> counts = new ObjectIntMap<>();
        for(Building build : control.input.commandBuildings){
            if(build == null || !build.isValid() || build.block == null) continue;
            counts.increment(build.block);
        }
        for(var entry : counts){
            list.add(new Image(entry.key.uiIcon)).size(28f).pad(2f).tooltip(entry.key.localizedName);
            list.add(Integer.toString(entry.value)).padRight(8f);
        }
        table.add(list).left().growX().row();
        table.add(Core.bundle.get("client.sonka.rts.rally")).color(Color.lightGray).left().pad(4f).growX();
    }

    // ---------- логика без UI ----------

    /** Свои юниты, которые подходят под фильтр и которых можно выбрать новой командой (не игроки, не спрятанные). */
    static Seq<Unit> pick(Team team, Kind kind, Seq<Unit> out){
        out.clear();
        if(team == null || team.data() == null) return out;
        for(Unit unit : team.data().units){
            if(unit != null && unit.isValid() && !unit.isPlayer() && unit.isCommandable() && !InputHandler.commandHides(unit) && match(unit, kind)){
                out.add(unit);
            }
        }
        return out;
    }

    static boolean match(Unit unit, Kind kind){
        float wound = wound();
        return switch(kind){
            case flying -> unit.type.flying;
            case naval -> unit.type.naval;
            case ground -> !unit.type.flying && !unit.type.naval;
            //помощь: строители и лекари; атака: всё вооружённое, что не помогает
            case support -> unit.type.buildSpeed > 0f || unit.type.canHeal;
            case offense -> unit.type.weapons.size > 0 && unit.type.buildSpeed <= 0f && !unit.type.canHeal;
            case high -> unit.healthf() >= wound;
            case low -> unit.healthf() < wound;
        };
    }

    static boolean production(Building build){
        Block block = build.block;
        return block instanceof UnitFactory || block instanceof Reconstructor || block instanceof UnitAssembler;
    }

    /** Свои работающие фабрики, пересборщики и сборщики команды {@code team} в {@code out}. */
    static Seq<Building> factories(Team team, Seq<Building> out){
        out.clear();
        if(team == null || team.data() == null) return out;
        for(Building build : team.data().buildings){
            if(build != null && build.isValid() && build.team == team && production(build)) out.add(build);
        }
        return out;
    }

    // ---------- действия ----------

    /** Выбрать все свои фабрики; юниты из выделения убираются (командовать можно или теми, или другими). */
    public static void selectFactories(){
        if(player == null || player.team() == null) return;
        factories(player.team(), control.input.commandBuildings);
        control.input.selectedUnits.clear();
        toast(Core.bundle.format("client.sonka.rts.factories.selected", control.input.commandBuildings.size));
        changed();
    }

    public static void clearFactories(){
        int size = control.input.commandBuildings.size;
        control.input.commandBuildings.clear();
        toast(Core.bundle.format("client.sonka.rts.removed", size));
        changed();
    }

    /** ЛКМ ({@code removeOnly=false}) - выбрать всех подходящих, ПКМ - снять подходящих с выделения. */
    public static void apply(Kind kind, boolean removeOnly){
        if(player == null || player.team() == null) return;
        Seq<Unit> selected = control.input.selectedUnits;
        if(removeOnly){
            int before = selected.size;
            selected.removeAll(unit -> match(unit, kind));
            toast(Core.bundle.format("client.sonka.rts.removed", before - selected.size));
        }else{
            Seq<Unit> hits = pick(player.team(), kind, new Seq<>());
            if(hits.isEmpty()){
                toast(Core.bundle.format("client.sonka.rts.selected", 0));
                return;
            }
            //ЛКМ всегда выбирает: переключение «выбрать/снять» опустошало панель, а пустая панель перестраивалась каждый кадр
            control.input.commandBuildings.clear();
            selected.clear();
            selected.addAll(hits);
            toast(Core.bundle.format("client.sonka.rts.selected", hits.size));
        }
        //после клика: нажатая кнопка не должна уничтожаться внутри собственного touchUp
        changed();
    }

    private static void toast(String text){
        if(ui != null) ui.showInfoToast(text, 1.1f);
    }

    private static void changed(){
        Core.app.post(() -> Events.fire(Trigger.unitCommandChange));
    }
}

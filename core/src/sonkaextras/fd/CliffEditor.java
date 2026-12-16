package sonkaextras.fd;

import arc.*;
import arc.graphics.g2d.*;
import arc.math.geom.*;
import arc.scene.style.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.game.EventType.*;
import mindustry.ui.*;
import mindustry.world.*;
import mindustry.world.blocks.environment.*;

import static mindustry.Vars.*;

/**
 * Ручная правка сторон обрыва ({@link Cliff}) в редакторе карт. Ваниль скрывает блок обрыва из палитры
 * ({@code inEditor = false}): обрывы получаются только автогенерацией («Обрывы» в заливке / MapEditor.addCliffs), и поправить
 * одну клетку - например убрать лишнюю грань или дорисовать недостающую - нельзя. Идея из fk4b (CliffUtil/ToolContext:
 * «recalculateCliff» + ручной выбор сторон).
 * <p>
 * Что делает при включении: обрыв появляется в палитре блоков редактора, у него панель настройки - 8 переключателей сторон
 * (раскладка как у битов маски: {@code 3 2 1 / 4 c 0 / 5 6 7}, см. {@link Cliff#flipRotation}) и режим «Авто»; рисование
 * кистью/линией/заливкой ставит выбранную маску в {@code tile.data}. Всё идёт через штатный механизм редактора
 * ({@code saveConfig} + {@code placeEnded} + {@code lastConfig}), поэтому undo/redo работает как у остальных блоков
 * с данными (у обрыва {@code saveData = true}, прежние данные клетки пишутся в операцию до правки).
 * <p>
 * Отличия {@code sonka:} ключ {@code sonka-cliffeditor}, по умолчанию ВЫКЛЮЧЕНО - при выключенном тумблере ни один флаг
 * блока не тронут, поведение ванильное. «Авто» считает маску ровно как ваниль ({@code MapEditor.addCliffs}): бит i
 * поднят, если сосед i в пределах карты и НЕ статическая стена (обрыв статичен, край карты считается стеной). Авто-маска
 * зависит от соседей, а кисть/линия ставят клетки по одной, поэтому в «Авто» заодно поправляются соседние обрывы
 * ({@link #refreshNeighbors}) - иначе у площадки оставались бы грани внутрь. Стирание обрыва соседей не пересчитывает.
 */
public final class CliffEditor{
    public static final String key = "sonka-cliffeditor";

    /** Режим «Авто»: маска считается по соседям в момент установки. Иначе берётся {@link #mask}. */
    public static boolean auto = true;
    /** Ручная маска сторон (8 бит, раскладка Geometry.d8). */
    public static int mask = 0;

    private CliffEditor(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }

    /** Подписаться на загрузку клиента: тогда уже есть и блоки, и диалог редактора (палитру надо пересобрать). */
    public static void init(){
        Events.on(ClientLoadEvent.class, e -> apply());
    }

    /** Применить тумблер: показать/скрыть обрыв в палитре редактора и включить/выключить его настройку. */
    public static void apply(){
        boolean on = enabled();
        Block cliff = Blocks.cliff;
        if(cliff == null) return;

        cliff.inEditor = on;
        cliff.editorConfigurable = on;
        cliff.saveConfig = on;
        syncConfig();

        if(!headless && ui != null && ui.editor != null){
            ui.editor.rebuildBlockSelection();
        }
    }

    /** Положить текущий выбор в {@code lastConfig}: null = авто (placeEnded посчитает сам), число = ручная маска. */
    private static void syncConfig(){
        if(Blocks.cliff != null){
            Blocks.cliff.lastConfig = auto ? null : (Integer)(mask & 0xff);
        }
    }

    /** Авто-маска клетки: бит i поднят, если сосед i существует и не статическая стена. Формула ванили (MapEditor.addCliffs). */
    public static int autoMask(Tile tile){
        int bits = 0;
        for(int i = 0; i < 8; i++){
            Tile other = world.tile(tile.x + Geometry.d8[i].x, tile.y + Geometry.d8[i].y);
            if(other != null && !other.block().isStatic()){
                bits |= 1 << i;
            }
        }
        return bits;
    }

    /**
     * Поставить данные обрыва по конфигу: число - готовая маска, иначе авто. Только в редакторе и только при включённом тумблере.
     * Редактор карт живёт в состоянии меню и {@code rules.editor} там НЕ выставлен (это флаг игры в режиме редактора), поэтому
     * отсекаем не «всё, что не isEditor», а только обычную игру - там данные уже поставил Build.beginPlace.
     */
    public static void place(Tile tile, Object config){
        if(!enabled() || (state.isGame() && !state.isEditor())) return;
        if(config instanceof Integer i){
            tile.data = (byte)(int)i;
        }else{
            tile.data = (byte)autoMask(tile);
            refreshNeighbors(tile);
        }
    }

    /**
     * Соседние обрывы, чья маска до появления этой клетки совпадала с авто, теряют грань в её сторону. Настроенные
     * вручную (маска не авто) не трогаем.
     */
    private static void refreshNeighbors(Tile tile){
        if(!tile.block().isStatic()) return;
        for(int i = 0; i < 8; i++){
            Tile other = world.tile(tile.x + Geometry.d8[i].x, tile.y + Geometry.d8[i].y);
            if(other == null || other.block() != Blocks.cliff) continue;

            int now = autoMask(other);
            //(i + 4) % 8 - сторона соседа, которой он смотрит на новую клетку
            if((other.data & 0xff) != (now | (1 << (i + 4) % 8))) continue;

            if(editor != null) editor.addDataOp(other);
            other.data = (byte)now;
        }
    }

    /** Среднее колесо на обрыве: забрать его маску в ручной выбор (как редактор подхватывает цвет у цветной стены). */
    public static void pick(Tile tile){
        if(!enabled()) return;
        auto = false;
        mask = tile.data & 0xff;
        syncConfig();
    }

    public static void setAuto(boolean value){
        auto = value;
        syncConfig();
    }

    /** Переключить сторону {@code bit} (0..7) вручную; выключает «Авто». */
    public static void toggleSide(int bit){
        auto = false;
        mask ^= 1 << bit;
        mask &= 0xff;
        syncConfig();
    }

    public static boolean side(int bit){
        return (mask & (1 << bit)) != 0;
    }

    /** Панель настройки в редакторе: «Авто», сетка 3x3 из сторон с превью обрыва в центре. */
    public static void buildConfig(Table table){
        table.defaults().pad(2f);
        table.button("@client.cliffeditor.auto", Styles.togglet, () -> setAuto(!auto))
        .update(b -> b.setChecked(auto)).height(40f).growX().colspan(3).row();

        //раскладка: верхний ряд - y+1 (биты 3,2,1), средний - 4,центр,0, нижний - y-1 (биты 5,6,7)
        int[][] layout = {{3, 2, 1}, {4, -1, 0}, {5, 6, 7}};
        for(int[] row : layout){
            for(int bit : row){
                if(bit < 0){
                    Image preview = new Image();
                    preview.setScaling(Scaling.fit);
                    //в «Авто» маска заранее неизвестна (зависит от соседей) - превью пустое
                    TextureRegionDrawable drawable = new TextureRegionDrawable();
                    preview.update(() -> {
                        TextureRegion[] regions = ((Cliff)Blocks.cliff).cliffs;
                        TextureRegion region = auto || regions == null ? null : regions[mask & 0xff];
                        if(region != null) drawable.setRegion(region);
                        preview.setDrawable(region == null ? null : drawable);
                    });
                    table.add(preview).size(44f);
                }else{
                    table.button("" + bit, Styles.togglet, () -> toggleSide(bit))
                    .update(b -> b.setChecked(side(bit))).size(44f);
                }
            }
            table.row();
        }
        //sonka: без фиксированной ширины перенос не помогает - панель берёт ширину однострочного текста и раздувает весь редактор
        //(в ваниле так же: labelWrap(...).width(200f) у имени блока). 200 = ширина колонки палитры.
        table.add("@client.cliffeditor.hint").color(arc.graphics.Color.lightGray).wrap().width(200f).colspan(3).padTop(4f).row();
    }
}

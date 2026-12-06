package sonkaextras.fd;

import arc.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.client.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * Неподвижная линия от каждого спавна волны к ядру: наземный путь (цвет команды волны), морской (голубой) и прямая для
 * летунов (белая, тоньше). Порт {@code WavePath} из клиента fk4b (ветка FD); бегущие метки от ползунка «время спавна» остаются
 * как есть.
 * <p>
 * Отличия от оригинала: ключ {@code sonka-wavepath}, рисование на {@code drawOver} с возвратом {@code Draw.z}, а морской
 * путь строится только от спавнов на воде - иначе на любой сухопутной карте пришлось бы зря считать морское поле течения.
 * Как и в оригинале, при «времени спавна» на сплошной линии (ползунок &lt; 0) не рисуется: эту линию уже ведёт {@code Client.draw},
 * и путь двоился бы. Ещё не рисуется на клиенте при «времени спавна» 0: там поток поиска пути выключен.
 */
public final class WavePath{
    public static final String key = "sonka-wavepath";
    /** Больше этого числа спавнов не обрабатываем: на картах с десятками точек линии превращаются в кашу и грузят кадр. */
    static final int maxWalkSpawns = 24, maxFlyerSpawns = 16, maxSteps = 700;
    static final float rebuildPeriod = 90f;

    private static final Seq<FloatSeq> lines = new Seq<>();
    private static final IntSeq kinds = new IntSeq();
    private static int count;
    private static float acc = 999f;

    private WavePath(){}

    public static void init(){
        Events.run(Trigger.update, () -> {
            if(!state.isMenu()) update();
        });
        Events.run(Trigger.drawOver, () -> {
            if(ui == null || ui.hudfrag == null || ui.hudfrag.shown) draw();
        });
        Events.on(WorldLoadEvent.class, e -> {
            count = 0;
            acc = 999f;
        });
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    /** Сколько линий сейчас построено (для проверки в тестах). */
    static int count(){
        return count;
    }

    static int kind(int i){
        return kinds.get(i);
    }

    static FloatSeq line(int i){
        return lines.get(i);
    }

    static void reset(){
        count = 0;
        acc = 999f;
    }

    public static void update(){
        //sonka: на клиенте со «временем спавна» 0 поток поиска пути вообще не запущен (Pathfinder.run), поля там не считаются
        boolean noPathThread = net.client() && ClientVars.spawnTime == 0f;
        if(!enabled() || state.isMenu() || !state.rules.waves || ClientVars.spawnTime < 0f || noPathThread || spawner.countSpawns() >= 50){
            reset();
            return;
        }
        acc += Time.delta;
        if(acc < rebuildPeriod) return;
        acc = 0f;
        rebuild();
    }

    public static void draw(){
        if(!enabled() || count <= 0) return;
        float z = Draw.z();
        Draw.z(Layer.overlayUI);
        for(int i = 0; i < count; i++){
            FloatSeq line = lines.get(i);
            if(line.size < 4) continue;
            if(kinds.get(i) == 0) Draw.color(state.rules.waveTeam.color, 0.75f);
            else if(kinds.get(i) == 1) Draw.color(Color.sky, 0.55f);
            else Draw.color(Color.white, 0.35f);
            Lines.stroke(kinds.get(i) == 2 ? 1f : 1.4f);
            Lines.beginLine();
            for(int p = 0; p < line.size; p += 2){
                Lines.linePoint(line.items[p], line.items[p + 1]);
            }
            Lines.endLine();
        }
        Draw.reset();
        Draw.z(z);
    }

    static void rebuild(){
        count = 0;
        Pathfinder.Flowfield ground = pathfinder.getField(state.rules.waveTeam, Pathfinder.costGround, Pathfinder.fieldCore);
        //sonka: морское поле создаём лениво - только если нашёлся спавн на воде
        Pathfinder.Flowfield[] naval = {null};
        int[] walks = {0};
        spawner.eachGroundSpawn((Intc2)(x, y) -> {
            if(walks[0] >= maxWalkSpawns) return;
            Tile tile = world.tile(x, y);
            if(tile == null) return;
            walks[0]++;
            trace(tile, ground, 0);
            if(tile.floor().isLiquid){
                if(naval[0] == null) naval[0] = pathfinder.getField(state.rules.waveTeam, Pathfinder.costNaval, Pathfinder.fieldCore);
                trace(tile, naval[0], 1);
            }
        });
        int[] flyers = {0};
        spawner.eachFlyerSpawn((Floatc2)(x, y) -> {
            if(flyers[0] >= maxFlyerSpawns) return;
            flyers[0]++;
            Building core = Geometry.findClosest(x, y, indexer.getEnemy(state.rules.waveTeam, BlockFlag.core));
            if(core == null) return;
            FloatSeq line = take();
            line.add(x, y, core.x, core.y);
            kinds.add(2);
        });
    }

    private static void trace(Tile start, Pathfinder.Flowfield field, int kind){
        FloatSeq line = take();
        Tile tile = start;
        line.add(tile.worldx(), tile.worldy());
        for(int step = 0; step < maxSteps; step++){
            Tile next = pathfinder.getTargetTile(tile, field);
            if(next == null || next == tile) break;
            line.add(next.worldx(), next.worldy());
            tile = next;
        }
        if(line.size < 4){
            count--;
            return;
        }
        kinds.add(kind);
    }

    private static FloatSeq take(){
        FloatSeq line;
        if(count < lines.size){
            line = lines.get(count);
            line.clear();
        }else{
            line = new FloatSeq();
            lines.add(line);
        }
        if(kinds.size > count) kinds.size = count;
        count++;
        return line;
    }
}

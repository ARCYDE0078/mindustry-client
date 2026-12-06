package sonkaextras.fd;

import arc.*;
import arc.func.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.logic.*;
import mindustry.logic.LExecutor.*;
import mindustry.ui.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/**
 * Статус процессоров прямо на карте: остановленный показывает номер строки (красным), долгий
 * {@code wait} рисует кольцо прогресса, а у юнитов с флагом логики над головой пишется число флага
 * (цвет - по остатку от 8, чтобы разные флаги отличались с первого взгляда). Порт
 * {@code ProcessorStatus} из клиента fk4b (ветка FD), ключ {@code sonka-procstatus}. Только рисование.
 * <p>
 * От оригинала отличается тем, что: лямбды вынесены в поля (fk4b выделял по два замыкания на кадр),
 * на сильном отдалении ничего не рисуется (подписи нечитаемы, а обход зоны камеры дорог), и
 * {@code Draw.z} возвращается на место - иначе остаток слоя ломает отрисовку мира после нас.
 */
public final class ProcessorStatus{
    public static final String key = "sonka-procstatus";

    /** Ниже этого масштаба камеры подписи мельче читаемого - не рисуем вовсе. */
    static final float MIN_SCALE = 0.3f;
    /** Больше флагов за кадр не подписываем: на картах с роями юнитов это сплошной шум. */
    static final int MAX_FLAGS = 48;

    static final Color[] flagColors = {
        Color.valueOf("ff5a5a"), Color.valueOf("ffb020"), Color.valueOf("ffe14a"),
        Color.valueOf("3dde8a"), Color.valueOf("4ad4d4"), Color.valueOf("5b8cff"),
        Color.valueOf("c86bff"), Color.valueOf("ff8ad4")
    };

    private static int flagsDrawn;
    private static Font font;
    private static final Rect cam = new Rect();
    private static final Cons<Building> buildPass = ProcessorStatus::drawBuild;
    private static final Cons<Unit> unitPass = ProcessorStatus::drawFlag;

    private ProcessorStatus(){
    }

    public static void init(){
        Events.run(Trigger.drawOver, ProcessorStatus::draw);
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    static void draw(){
        if(!enabled() || state.isMenu() || player == null || renderer.camerascale < MIN_SCALE) return;
        font = Fonts.outline;
        if(font == null) return;
        boolean ints = font.usesIntegerPositions();
        float z = Draw.z();
        font.setUseIntegerPositions(false);
        font.getData().setScale(0.36f / Math.max(renderer.camerascale, 0.05f));
        Draw.z(Layer.overlayUI);

        Core.camera.bounds(cam).grow(tilesize * 6f);
        Groups.build.each(buildPass);

        flagsDrawn = 0;
        Groups.unit.intersect(cam.x, cam.y, cam.width, cam.height, unitPass);

        font.setColor(Color.white);
        font.getData().setScale(1f);
        font.setUseIntegerPositions(ints);
        Draw.reset();
        Draw.z(z);
    }

    private static void drawBuild(Building build){
        if(!(build instanceof LogicBuild logic) || !logic.isValid()) return;
        if(!cam.contains(logic.x, logic.y)) return;
        LExecutor exec = logic.executor;
        if(exec == null || exec.instructions == null || exec.counter == null) return;
        int index = (int)exec.counter.numval;
        if(index < 0 || index >= exec.instructions.length) return;
        LInstruction current = exec.instructions[index];
        if(exec.stop){
            label(logic.x, logic.y + logic.block.size * tilesize * 0.55f + 4f, "L" + index, Pal.remove);
        }else if(current instanceof WaitI wait && wait.value != null && wait.curTime > 0.5f && wait.value.num() > 0f){
            float frac = Mathf.clamp(wait.curTime / wait.value.numf());
            Draw.color(Pal.accent, 0.9f);
            Lines.stroke(1.6f);
            Lines.arc(logic.x, logic.y, logic.block.size * tilesize * 0.42f, frac, 90f);
            Draw.color();
            label(logic.x, logic.y + logic.block.size * tilesize * 0.55f + 4f, "L" + index, Pal.accent);
        }
    }

    private static void drawFlag(Unit unit){
        if(flagsDrawn >= MAX_FLAGS || unit == null || unit.dead() || unit.flag == 0d) return;
        if(unit.inFogTo(player.team())) return;
        flagsDrawn++;
        label(unit.x, unit.y + unit.hitSize * 0.55f + 3f, flagText(unit.flag), flagColor(unit.flag));
    }

    /** Цвет метки флага: остаток от деления на число цветов (отрицательные флаги тоже попадают в палитру). */
    static Color flagColor(double flag){
        return flagColors[Math.floorMod((int)Math.round(flag), flagColors.length)];
    }

    /** Целый флаг - без дроби, дробный - до 2 знаков (как в окне процессора). */
    static String flagText(double flag){
        return Math.abs(flag - Math.rint(flag)) < 1e-4 ? Long.toString(Math.round(flag)) : Strings.fixed((float)flag, 2);
    }

    private static void label(float x, float y, String text, Color color){
        font.setColor(color);
        font.draw(text, x - 24f, y, 48f, Align.center, false);
    }
}

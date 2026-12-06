package sonkaextras.fd;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.logic.*;
import mindustry.ui.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/**
 * Наведи курсор на здание - подсветятся процессоры, которые его линкуют или читают/пишут через
 * {@code getblock}/{@code setblock} (подпись над процессором - номер строки кода, либо «связь»,
 * если процессор лишь слинкован). Порт {@code ProcessorUse} из клиента fk4b (ветка FD), переписан
 * под наш стиль: ключ {@code sonka-procref}, отрисовка на {@code Trigger.drawOver}, пересчёт не чаще
 * раза в {@link #SCAN_GAP_MS} мс (fk4b пересчитывал на каждую смену здания под курсором, а это
 * разбор кода до 700 процессоров - при быстром движении мыши по плотной застройке дорого).
 * <p>
 * Только чтение: ничего не шлёт на сервер, не трогает процессоры.
 */
public final class ProcessorUse{
    public static final String key = "sonka-procref";

    /** Больше процессоров за один пересчёт не разбираем (защита от карт с тысячами процессоров). */
    static final int MAX_SCANNED = 700;
    /** Больше подсвеченных не рисуем: читается только горстка, остальное - шум. */
    static final int MAX_SHOWN = 24;
    /** Код длиннее не разбираем: честные программы укладываются в {@link LExecutor#maxInstructions}. */
    static final int MAX_CODE_CHARS = 80_000;
    /** Минимальный промежуток между пересчётами при смене здания под курсором. */
    static final long SCAN_GAP_MS = 120;

    private static final IntSeq poses = new IntSeq();
    private static final IntSeq lines = new IntSeq();
    private static int targetPos = -2;
    private static long lastScan;
    private static int scanned;

    private ProcessorUse(){
    }

    public static void init(){
        Events.run(Trigger.update, ProcessorUse::update);
        Events.run(Trigger.drawOver, ProcessorUse::draw);
        Events.on(WorldLoadEvent.class, e -> clear());
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    static void update(){
        if(!enabled() || state.isMenu() || player == null || control.input == null || Core.scene == null
            || Core.scene.hasMouse() || Core.scene.hasDialog()){
            if(targetPos != -2) clear();
            return;
        }
        Building hovered = world.buildWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        int pos = hovered == null ? -1 : hovered.pos();
        if(pos == targetPos) return;
        //смена цели: пересчёт откладываем, если предыдущий был только что (позже сработает снова - targetPos ещё старый)
        if(hovered != null && Time.timeSinceMillis(lastScan) < SCAN_GAP_MS) return;
        lastScan = Time.millis();
        targetPos = pos;
        poses.clear();
        lines.clear();
        if(hovered == null) return;

        int tx = hovered.tileX(), ty = hovered.tileY();
        scanned = 0;
        Groups.build.each(build -> {
            if(scanned >= MAX_SCANNED || poses.size >= MAX_SHOWN) return;
            if(!(build instanceof LogicBuild logic) || !logic.isValid()) return;
            scanned++;
            if(logic.team != player.team() && !logic.block.privileged) return;
            int line = codeLine(logic.executor, logic.code, tx, ty);
            if(line < 0 && !linksTo(logic, tx, ty)) return;
            poses.add(logic.pos());
            lines.add(line);
        });
    }

    static void draw(){
        if(!enabled() || poses.isEmpty() || player == null || state.isMenu()) return;
        Font font = Fonts.outline;
        boolean ints = font != null && font.usesIntegerPositions();
        float z = Draw.z();
        if(font != null){
            font.setUseIntegerPositions(false);
            font.getData().setScale(0.38f / Math.max(renderer.camerascale, 0.05f));
        }
        Draw.z(Layer.overlayUI);
        Building hovered = targetPos < 0 ? null : world.build(targetPos);
        for(int i = 0; i < poses.size; i++){
            Building build = world.build(poses.get(i));
            if(!(build instanceof LogicBuild logic) || !logic.isValid()) continue;
            Drawf.square(logic.x, logic.y, logic.block.size * tilesize * 0.5f + 2f, Pal.logicOperations);
            if(hovered != null) Drawf.dashLine(Pal.logicOperations, hovered.x, hovered.y, logic.x, logic.y);
            if(font == null) continue;
            int line = lines.get(i);
            String text = line >= 0 ? "L" + line : Core.bundle.get("client.sonka.procref.link");
            font.setColor(Pal.logicOperations);
            font.draw(text, logic.x - 28f, logic.y + logic.block.size * tilesize * 0.5f + 8f, 56f, Align.center, false);
        }
        if(font != null){
            font.setColor(Color.white);
            font.getData().setScale(1f);
            font.setUseIntegerPositions(ints);
        }
        Draw.reset();
        Draw.z(z);
    }

    static void clear(){
        targetPos = -2;
        poses.clear();
        lines.clear();
    }

    /** Подсвеченные позиции процессоров (для тестов). */
    static IntSeq shown(){
        return poses;
    }

    static boolean linksTo(LogicBuild logic, int tx, int ty){
        if(logic.links == null) return false;
        for(int i = 0; i < logic.links.size; i++){
            LogicLink link = logic.links.get(i);
            if(link != null && link.x == tx && link.y == ty) return true;
        }
        return false;
    }

    /**
     * Номер первой строки, где процессор обращается к клетке (tx, ty) через getblock/setblock, либо -1.
     * Нумерация - по строкам исходника кода (как в окне процессора, пустые строки считаются).
     */
    public static int codeLine(LExecutor exec, String code, int tx, int ty){
        if(code == null || code.isEmpty() || code.length() > MAX_CODE_CHARS) return -1;
        int line = 0;
        int start = 0;
        while(start <= code.length() && line <= LExecutor.maxInstructions){
            int end = code.indexOf('\n', start);
            if(end < 0) end = code.length();
            if(end > start && matches(exec, code.substring(start, end), tx, ty)) return line;
            if(end >= code.length()) break;
            start = end + 1;
            line++;
        }
        return -1;
    }

    /** Порядок токенов getblock/setblock: оп-код, слой, результат/блок, x, y. */
    static boolean matches(LExecutor exec, String row, int tx, int ty){
        row = row.trim();
        if(row.isEmpty() || row.charAt(0) == '#') return false;
        int space = row.indexOf(' ');
        if(space <= 0) return false;
        String op = row.substring(0, space);
        if(!op.equals("getblock") && !op.equals("setblock")) return false;
        String[] tok = row.split("\\s+");
        if(tok.length < 5) return false;
        return coord(exec, tok[3], tx) && coord(exec, tok[4], ty);
    }

    /** Координата - число-литерал либо имя переменной, чьё СЕЙЧАС значение равно клетке. */
    static boolean coord(LExecutor exec, String token, int tile){
        if(token == null || token.isEmpty()) return false;
        try{
            return Math.round(Double.parseDouble(token)) == tile;
        }catch(NumberFormatException ignored){
            if(exec == null || exec.vars == null) return false;
            for(LVar var : exec.vars){
                if(var != null && token.equals(var.name) && !var.isobj && Math.round(var.numval) == tile) return true;
            }
            return false;
        }
    }
}

package sonkaextras;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.client.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.logic.*;
import mindustry.logic.LStatements.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import org.junit.jupiter.api.*;
import sonkaextras.procdriver.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Автопостройка схемы через процессор. Статика: сгенерированный mlog разбирается без ошибок и влезает в лимиты движка
 * (1000 инструкций, 500 меток), код детерминирован. Динамика на настоящем движке: реальный процессор исполняет код,
 * реальные поли строят блоки; клиент (AutoBuildJob) переписывает код пачками и доставляет конфиги.
 */
public class AutoBuildTest{
    static java.lang.reflect.Method updateEntities;

    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    void setup(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.playing);
        state.rules.limitMapArea = false;
        state.rules.fog = false;
        state.rules.infiniteResources = true;
        state.rules.unitCapVariable = false;
        state.rules.unitCap = 1000;
        state.rules.logicUnitBuild = true;
        state.rules.possessionAllowed = true;
        Tiles tiles = world.resize(100, 100);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        ClientVars.configs.clear();
        Core.settings.put("sonka-procdriver", true);
        Core.settings.put(AutoBuildShift.enabledKey, true);
        new AutoBuildRole().reset(); //задания живут в статике между тестами
        player = null;
    }

    @AfterEach
    void teardown(){
        player = null;
    }

    //region статика

    static Seq<AutoBuildJob.Slot> slots(UnitType type, int units, int perUnit, Block block, int rot){
        var out = new Seq<AutoBuildJob.Slot>();
        for(int u = 0; u < units; u++){
            var s = new AutoBuildJob.Slot(u);
            for(int i = 0; i < perUnit; i++){
                s.plans.add(new AutoBuildJob.Plan(10 + i, 10 + u, rot, block, null));
            }
            out.add(s);
        }
        return out;
    }

    static Seq<LStatement> parse(String code){
        var st = LAssembler.read(code, false);
        for(var s : st) assertFalse(s instanceof InvalidStatement, "ошибка разбора mlog в:\n" + code);
        return st;
    }

    @Test
    void codeParsesAndMatchesInstructionCount(){
        for(var block : new Block[]{Blocks.conveyor, Blocks.duo, Blocks.router}){
            var slots = slots(UnitTypes.poly, 3, 4, block, 2);
            String code = AutoBuildJob.code(UnitTypes.poly, slots);
            var st = parse(code);
            assertEquals(AutoBuildJob.instructions(slots, UnitTypes.poly), st.size, "число инструкций: " + block.name + "\n" + code);
            assertTrue(code.startsWith(ProcDriver.marker + AutoBuildRole.ID + "\n"));
        }
    }

    @Test
    void worstCaseFitsEngineLimits(){
        //максимум юнитов и максимальная по бюджету пачка: ни инструкций больше 1000, ни меток больше 500
        for(var block : new Block[]{Blocks.conveyor, Blocks.duo}){
            int per = AutoBuildJob.MAX_PER_UNIT;
            Seq<AutoBuildJob.Slot> slots;
            while(AutoBuildJob.instructions(slots = slots(UnitTypes.poly, AutoBuildJob.MAX_UNITS, per, block, 1), UnitTypes.poly) > AutoBuildJob.MAX_INSTR) per--;
            assertTrue(per >= 5, "в бюджет влезает осмысленная пачка: " + per);
            String code = AutoBuildJob.code(UnitTypes.poly, slots);
            var st = parse(code);
            int labels = 0;
            for(String line : code.split("\n")) if(line.endsWith(":")) labels++;
            assertTrue(st.size <= LExecutor.maxInstructions, "инструкций: " + st.size);
            assertTrue(labels <= 500, "меток: " + labels);
        }
    }

    @Test
    void codeIsDeterministic(){
        var a = AutoBuildJob.code(UnitTypes.poly, slots(UnitTypes.poly, 2, 3, Blocks.conveyor, 1));
        var b = AutoBuildJob.code(UnitTypes.poly, slots(UnitTypes.poly, 2, 3, Blocks.conveyor, 1));
        assertEquals(a, b);
    }

    @Test
    void emptySlotsGiveIdle(){
        assertEquals(AutoBuildJob.idle(), AutoBuildJob.code(UnitTypes.poly, new Seq<>()));
        var st = parse(AutoBuildJob.idle());
        assertEquals(1, st.size);
    }

    @Test
    void rotationCheckOnlyReadsRotationOfTheRightBlock(){
        //регресс: у блока с поворотом `jump skip equal t @блок` пропускал бы неверно повёрнутый блок, а проверка
        //поворота при пустом тайле (b = null -> 0) ложно «совпадала» с поворотом 0
        var slots = slots(UnitTypes.poly, 1, 1, Blocks.conveyor, 0);
        String code = AutoBuildJob.code(UnitTypes.poly, slots);
        int get = code.indexOf("ucontrol getBlock");
        int notEq = code.indexOf("notEqual t @conveyor");
        int sensor = code.indexOf("sensor r b @rotation");
        assertTrue(get >= 0 && notEq > get && sensor > notEq, code);
        assertFalse(code.contains("jump s0_0 equal t @conveyor"), "для блоков с поворотом нет прямого пропуска по типу:\n" + code);
    }

    @Test
    void sameConfigHandlesArraysAndPointSets(){
        assertTrue(AutoBuildJob.sameConfig(null, null));
        assertFalse(AutoBuildJob.sameConfig(null, Items.copper));
        assertTrue(AutoBuildJob.sameConfig(Items.copper, Items.copper));
        assertFalse(AutoBuildJob.sameConfig(Items.copper, Items.lead));
        assertTrue(AutoBuildJob.sameConfig(new byte[]{1, 2}, new byte[]{1, 2}));
        assertFalse(AutoBuildJob.sameConfig(new byte[]{1, 2}, new byte[]{1, 3}));
        //узел питания не гарантирует порядок связей
        assertTrue(AutoBuildJob.sameConfig(new Point2[]{new Point2(1, 0), new Point2(0, 2)}, new Point2[]{new Point2(0, 2), new Point2(1, 0)}));
        assertFalse(AutoBuildJob.sameConfig(new Point2[]{new Point2(1, 0)}, new Point2[]{new Point2(1, 0), new Point2(0, 2)}));
        assertTrue(AutoBuildJob.sameConfig(new Point2(3, 4), new Point2(3, 4)));
    }

    //endregion
    //region движок

    static void tick(){
        try{
            if(updateEntities == null){
                updateEntities = mindustry.core.Logic.class.getDeclaredMethod("updateEntities");
                updateEntities.setAccessible(true);
            }
            state.teams.updateTeamStats();
            updateEntities.invoke(logic);
            Time.update();
        }catch(Exception e){
            throw new RuntimeException(e);
        }
    }

    LogicBuild processor(int x, int y){
        //гипер-процессору нужен криофлюид (без него эффективность 0 и код не идёт); логический - без потребления
        world.tile(x, y).setBlock(Blocks.logicProcessor, Team.sharded, 0);
        var b = (LogicBuild)world.tile(x, y).build;
        b.ipt = 8;
        return b;
    }

    Seq<Unit> polys(int n, float x, float y){
        var out = new Seq<Unit>();
        for(int i = 0; i < n; i++){
            Unit u = UnitTypes.poly.create(Team.sharded);
            u.set(x + i * 4f, y);
            u.add();
            out.add(u);
        }
        return out;
    }

    /** Одна «встреча» клиента и процессора: скан драйвера каждые 6 тиков, запись кода как делает сервер. */
    int run(AutoBuildJob job, LogicBuild proc, int maxTicks, java.util.function.BooleanSupplier until){
        int writes = 0;
        for(int t = 0; t < maxTicks; t++){
            if(t % 6 == 0){
                String want = job.update(Team.sharded);
                if(!want.equals(proc.code)){
                    proc.updateCode(want);
                    writes++;
                }
            }
            tick();
            if(until.getAsBoolean()) break;
        }
        return writes;
    }

    boolean allBuilt(AutoBuildJob job){
        for(var p : job.plans) if(!AutoBuildJob.built(p, Team.sharded)) return false;
        return true;
    }

    Seq<BuildPlan> line(Block block, int x0, int y, int n, int rot){
        var out = new Seq<BuildPlan>();
        for(int i = 0; i < n; i++) out.add(new BuildPlan(x0 + i, y, rot, block));
        return out;
    }

    @Test
    void processorBuildsSchematicWithTwoUnits(){
        var proc = processor(5, 5);
        polys(2, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        var queue = line(Blocks.conveyor, 30, 30, 8, 1);
        queue.addAll(line(Blocks.duo, 30, 33, 3, 0));
        assertEquals(11, job.take(queue));

        int writes = run(job, proc, 60 * 60, () -> allBuilt(job));
        assertTrue(allBuilt(job), "всё построено; готово " + job.doneCount + "/" + job.total() + ", код:\n" + proc.code);
        assertTrue(writes <= 6, "код переписан пачками, а не на каждый блок: " + writes);
        job.update(Team.sharded);
        for(int i = 0; i < 30; i++) tick();
        run(job, proc, 450, () -> false); //отвязка юнитов (300 тиков), затем заглушка
        assertTrue(job.finished, "после готовности задание закрыто");
        assertEquals(AutoBuildJob.idle(), proc.code, "процессор получил заглушку");
        assertEquals(0, job.total(), "схема забыта: заново её строить некому");
        assertEquals(11, job.lastDone, job.statusText());
    }

    @Test
    void unitsAreReleasedWhenSchematicIsDone(){
        var proc = processor(5, 5);
        var us = polys(3, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        for(int row = 0; row < 4; row++) job.take(line(Blocks.conveyor, 30, 30 + 2 * row, 50, 1));
        run(job, proc, 120, () -> false);
        assertEquals(java.util.List.of(1, 2, 3), flags(us), "пока строят, у юнитов номера цепочек");
        run(job, proc, 60 * 240, () -> job.finished);
        assertTrue(job.finished, "построено");
        run(job, proc, 450, () -> false);
        assertEquals(java.util.List.of(0, 0, 0), flags(us), "после отвязки флаги сняты, код:\n" + proc.code);
        for(var u : us) assertFalse(u.controller() instanceof LogicAI, "юнит возвращён своему ИИ: " + u.controller());
        assertEquals(AutoBuildJob.idle(), proc.code);
    }

    @Test
    void deletedSchematicIsNotRebuilt(){
        var proc = processor(5, 5);
        polys(2, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 8, 1));
        run(job, proc, 60 * 40, () -> allBuilt(job));
        run(job, proc, 450, () -> false);
        assertEquals(0, job.total(), "задание отвязалось от схемы");
        assertEquals(AutoBuildJob.idle(), proc.code);

        //игрок снёс половину схемы: код процессора - заглушка, у задания планов нет, строить некому
        for(int x = 30; x < 34; x++) world.tile(x, 30).setAir();
        run(job, proc, 600, () -> false);
        for(int x = 30; x < 34; x++) assertSame(Blocks.air, world.tile(x, 30).block(), "снесённый блок не вернулся: " + x);
        assertEquals(0, job.total());
        assertEquals(AutoBuildJob.idle(), proc.code);
    }

    @Test
    void builtPlanStaysDoneEvenIfRemovedLater(){
        //без юнитов: проверяется только учёт. Построенное (стоит в мире) -> сделано; снесли -> сделанным и остаётся
        var job = new AutoBuildJob(0, UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 3, 1));
        for(int x = 30; x < 33; x++) world.tile(x, 30).setBlock(Blocks.conveyor, Team.sharded, 1);
        job.update(Team.sharded);
        assertEquals(3, job.lastDone, "всё построено - задание сразу отвязалось");
        world.tile(31, 30).setAir();
        for(int i = 0; i < 30; i++){
            tick();
            job.update(Team.sharded);
        }
        assertSame(Blocks.air, world.tile(31, 30).block());
        assertEquals(0, job.total(), "всё готово - схема забыта, снесённый блок не вернулся в план");
        assertEquals(3, job.lastDone);
    }

    @Test
    void releaseCodeParses(){
        var st = parse(AutoBuildJob.release(UnitTypes.poly));
        assertTrue(st.size <= 20, "отвязка короткая: " + st.size);
        assertTrue(AutoBuildJob.release(UnitTypes.poly).startsWith(ProcDriver.marker + AutoBuildRole.ID + "\n"));
    }

    @Test
    void rotationZeroOnEmptyTileIsBuilt(){
        var proc = processor(5, 5);
        polys(1, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 3, 0));
        run(job, proc, 60 * 30, () -> allBuilt(job));
        assertTrue(allBuilt(job), "конвейеры с поворотом 0 построены, код:\n" + proc.code);
        assertEquals(0, world.tile(31, 30).build.rotation);
    }

    @Test
    void wrongRotationIsFixed(){
        var proc = processor(5, 5);
        polys(1, 40 * tilesize, 40 * tilesize);
        world.tile(30, 30).setBlock(Blocks.conveyor, Team.sharded, 3);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 1, 1));
        run(job, proc, 60 * 30, () -> allBuilt(job));
        assertEquals(1, world.tile(30, 30).build.rotation, "поворот исправлен");
    }

    @Test
    void failedPlansDoNotBlockFinish(){
        var proc = processor(5, 5);
        polys(1, 40 * tilesize, 40 * tilesize);
        //под второй план - глубокая вода: конвейер там не поставить никому и никогда (чужая стена без ядер со временем
        //становилась бы ничьей и перестала бы мешать)
        world.tile(31, 30).setFloor(Blocks.deepwater.asFloor());
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 3, 1));
        run(job, proc, 60 * 120, () -> job.finished);
        assertTrue(job.finished, "задание закрылось, а негодный план отброшен: " + job.statusText());
        String dbg = " done=" + job.doneCount + " failed=" + job.failedCount + " tile31=" + world.tile(31, 30).block() + "/" + world.tile(31, 30).team() + " plans=" + job.plans.map(q -> q.x + ":" + (q.done ? "D" : "") + (q.failed ? "F" : "") + q.invalid).toString();
        assertEquals(1, job.lastFailed, dbg);
        assertEquals(2, job.lastDone, dbg);
    }

    @Test
    void noFreeUnitsLeavesStatusAndIdles(){
        var proc = processor(5, 5);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 3, 1));
        String code = job.update(Team.sharded);
        assertEquals(AutoBuildJob.idle(), code);
        assertEquals(0, job.unitCount);
        assertFalse(job.finished);
    }

    @Test
    void playerControlledUnitIsNotTaken(){
        var proc = processor(5, 5);
        var us = polys(2, 40 * tilesize, 40 * tilesize);
        Player p = Player.create();
        p.team(Team.sharded);
        p.add(); //без добавления в мир игрок «невалидный контроллер» и юнит тут же возвращается к своему ИИ
        p.unit(us.first());
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 3, 1));
        tick();
        var free = job.freeUnits(Team.sharded);
        assertEquals(1, free.size, "p.unit=" + p.unit() + " us0=" + us.first() + " isPlayer=" + us.first().isPlayer() + " ctrl=" + us.first().controller());
        assertSame(us.get(1), free.first());
    }

    static java.util.List<Integer> flags(Seq<Unit> us){
        var out = new java.util.ArrayList<Integer>();
        for(var u : us) out.add((int)u.sense(mindustry.logic.LAccess.flag));
        java.util.Collections.sort(out);
        return out;
    }

    @Test
    void initSectionParsesAndMatchesInstructionCount(){
        for(var block : new Block[]{Blocks.conveyor, Blocks.duo}){
            var slots = slots(UnitTypes.poly, 3, 4, block, 2);
            String code = AutoBuildJob.code(UnitTypes.poly, slots, true);
            var st = parse(code);
            assertEquals(AutoBuildJob.instructions(slots, UnitTypes.poly, true), st.size, code);
            assertTrue(code.contains("ucontrol flag i"), code);
            assertFalse(AutoBuildJob.code(UnitTypes.poly, slots, false).contains("ucontrol flag"), "без разметки флаги не трогаем");
            //с разметкой на 14 инструкций длиннее, и ровно на столько, сколько заявлено
            assertEquals(AutoBuildJob.INIT, AutoBuildJob.instructions(slots, UnitTypes.poly, true) - AutoBuildJob.instructions(slots, UnitTypes.poly, false));
        }
    }

    @Test
    void flagsAreHandedOutOnceAndSurviveRewrites(){
        var proc = processor(5, 5);
        var us = polys(3, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        //планов много: за 120 тиков схема не достроится (иначе юниты отвяжутся и флаги пропадут)
        for(int row = 0; row < 4; row++) job.take(line(Blocks.conveyor, 30, 30 + 2 * row, 50, 1));
        run(job, proc, 7, () -> false); //на 0-м тике мир юнитов ещё не видит, настоящая запись - на 6-м
        assertTrue(proc.code.contains("ucontrol flag i"), "первая настоящая запись несёт разметку:\n" + proc.code);
        run(job, proc, 120, () -> false);
        assertEquals(java.util.List.of(1, 2, 3), flags(us), "каждому юниту свой номер цепочки, код:\n" + proc.code);

        //ещё планы -> новая пачка, но состав юнитов тот же: разметки нет, флаги на месте
        job.take(line(Blocks.conveyor, 30, 40, 50, 1));
        var before = new java.util.HashMap<Integer, Double>();
        for(var u : us) before.put(u.id, u.sense(mindustry.logic.LAccess.flag));
        run(job, proc, 120, () -> false);
        assertFalse(job.finished, "ещё строим");
        assertFalse(proc.code.contains("ucontrol flag i"), "состав не менялся - флаги второй раз не раздаём:\n" + proc.code);
        for(var u : us) assertEquals(before.get(u.id), u.sense(mindustry.logic.LAccess.flag), "флаг юнита не сменился");

        //достроили - отвязка: флаги сняты
        run(job, proc, 60 * 240, () -> job.finished);
        assertTrue(job.finished, "построено, код:\n" + proc.code);
        run(job, proc, 450, () -> false);
        assertEquals(java.util.List.of(0, 0, 0), flags(us), "после отвязки флаги сняты");
    }

    @Test
    void newUnitTriggersReinit(){
        var proc = processor(5, 5);
        var us = polys(2, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        //планов много: за 10 секунд три строителя не справятся, задание не закроется само
        for(int row = 0; row < 4; row++) job.take(line(Blocks.conveyor, 30, 30 + 2 * row, 50, 1));
        run(job, proc, 200, () -> false);
        assertEquals(java.util.List.of(1, 2), flags(us));

        us.addAll(polys(1, 42 * tilesize, 40 * tilesize));
        run(job, proc, 400, () -> false);
        assertEquals(java.util.List.of(1, 2, 3), flags(us), "новый юнит получил номер, прежние остались уникальными:\n" + proc.code);
    }

    @Test
    void initSkipsPlayerControlledUnit(){
        var proc = processor(5, 5);
        var us = polys(3, 40 * tilesize, 40 * tilesize);
        Player pl = Player.create();
        pl.team(Team.sharded);
        pl.add();
        pl.unit(us.first());
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        for(int row = 0; row < 4; row++) job.take(line(Blocks.conveyor, 30, 30 + 2 * row, 50, 1));
        run(job, proc, 200, () -> false);
        assertEquals(java.util.List.of(0, 1, 2), flags(us), "юнит игрока без флага, остальным номера подряд без пропусков:\n" + proc.code);
        assertEquals(0d, us.first().sense(mindustry.logic.LAccess.flag));
    }

    @Test
    void pausedJobWritesIdle(){
        var proc = processor(5, 5);
        polys(1, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 3, 1));
        tick();
        assertNotEquals(AutoBuildJob.idle(), job.update(Team.sharded));
        job.paused = true;
        assertEquals(AutoBuildJob.idle(), job.update(Team.sharded));
        job.paused = false;
        assertNotEquals(AutoBuildJob.idle(), job.update(Team.sharded));
    }

    @Test
    void breakingPlansAreNotTaken(){
        var job = new AutoBuildJob(0, UnitTypes.poly);
        var q = line(Blocks.conveyor, 30, 30, 2, 1);
        q.add(new BuildPlan(40, 40));
        assertEquals(2, job.take(q));
    }

    @Test
    void takeOnSameTileKeepsLastPlan(){
        var job = new AutoBuildJob(0, UnitTypes.poly);
        var q = new Seq<BuildPlan>();
        q.add(new BuildPlan(30, 30, 0, Blocks.conveyor));
        q.add(new BuildPlan(30, 30, 1, Blocks.router));
        job.take(q);
        assertEquals(1, job.total());
        assertSame(Blocks.router, job.plans.first().block);
    }

    @Test
    void configIsDeliveredAfterBuild(){
        var proc = processor(5, 5);
        polys(1, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        //мост с относительным конфигом: ucontrol build его передать не умеет, доставляет клиент
        var q = new Seq<BuildPlan>();
        q.add(new BuildPlan(30, 30, 0, Blocks.itemBridge, new Point2(3, 0)));
        q.add(new BuildPlan(33, 30, 0, Blocks.itemBridge, null));
        job.take(q);
        run(job, proc, 60 * 40, () -> allBuilt(job));
        assertTrue(allBuilt(job), "мосты построены");
        //даём клиенту проходы: он должен поставить в очередь ConfigRequest на мост
        for(int i = 0; i < 120 && ClientVars.configs.isEmpty(); i++){
            tick();
            if(i % 6 == 0) job.update(Team.sharded);
        }
        assertFalse(ClientVars.configs.isEmpty(), "конфиг моста поставлен в очередь на отправку");
        assertTrue(job.cfgPending >= 1);
        assertEquals(2, job.total(), "пока настройки не доставлены, схему не забываем");
    }

    @Test
    void deletedMidJobIsNotRebuilt(){
        var proc = processor(5, 5);
        polys(2, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        for(int row = 0; row < 4; row++) job.take(line(Blocks.conveyor, 30, 30 + 2 * row, 50, 1));
        run(job, proc, 60 * 60, () -> job.doneCount >= 40);
        assertTrue(job.doneCount >= 40, "что-то уже построено: " + job.doneCount);
        assertFalse(job.finished);

        //волна 1: игрок сносит построенное, пока оно ещё сидит в коде процессора. Пока клиент не переписал код, юнит по
        //старой пачке успевает вернуть часть блоков - это допустимо, важно, что после перезаписи ничего не возвращается
        String codeBefore = proc.code;
        int k = 0;
        for(var p : job.plans) if(p.done && AutoBuildJob.built(p, Team.sharded) && (k++ & 1) == 0) world.tile(p.x, p.y).setAir(); //каждый второй
        run(job, proc, 120, () -> !proc.code.equals(codeBefore));
        assertNotEquals(codeBefore, proc.code, "клиент переписал код без снесённого");

        //волна 2: остальное построенное, чего в новом коде уже нет (сделано и не в пачке), плюс всё, что юниты успели вернуть из волны 1.
        //Вернуться оно не вправе ни при каком раскладе
        var gone = new Seq<Plan2>();
        for(var p : job.plans){
            if(p.done && !p.inCode && AutoBuildJob.built(p, Team.sharded)){
                world.tile(p.x, p.y).setAir();
                gone.add(new Plan2(p.x, p.y));
            }
        }
        assertTrue(gone.size >= 10, "во второй волне есть что сносить: " + gone.size);
        run(job, proc, 60 * 300, () -> job.finished && job.total() == 0);
        assertTrue(job.finished, "остальное достроено, код:\n" + proc.code);
        for(var g : gone) assertSame(Blocks.air, world.tile(g.x, g.y).block(), "снесённое строится заново: " + g.x + "," + g.y);
    }

    record Plan2(int x, int y){}

    @Test
    void newSchematicDuringReleaseReinitializesFlags(){
        var proc = processor(5, 5);
        var us = polys(2, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        job.take(line(Blocks.conveyor, 30, 30, 8, 1));
        run(job, proc, 60 * 40, () -> job.finished);
        assertTrue(job.finished);
        run(job, proc, 40, () -> false); //отвязка идёт: код release уже записан
        assertEquals(AutoBuildJob.release(UnitTypes.poly), proc.code);

        //игрок поставил новую схему, пока процессор ещё отвязывал юниты
        for(int row = 0; row < 4; row++) job.take(line(Blocks.conveyor, 30, 40 + 2 * row, 50, 1));
        assertFalse(job.finished == true && job.total() == 0);
        run(job, proc, 400, () -> false);
        assertEquals(java.util.List.of(1, 2), flags(us), "новая схема - юниты снова размечены, код:\n" + proc.code);
    }

    @Test
    void statusShowsDetachedAfterFinish(){
        var proc = processor(5, 5);
        polys(2, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        assertEquals(Core.bundle.get("client.sonka.autobuild.st.empty"), job.statusText());
        job.take(line(Blocks.conveyor, 30, 30, 8, 1));
        run(job, proc, 60 * 40, () -> job.finished);
        assertEquals(8, job.lastDone);
        assertEquals(0, job.lastFailed);
        assertEquals(Core.bundle.format("client.sonka.autobuild.st.detached", 8, 0), job.statusText());
    }

    @Test
    void noConfigIsSentToRemovedBlock(){
        var proc = processor(5, 5);
        polys(1, 40 * tilesize, 40 * tilesize);
        var job = new AutoBuildJob(proc.pos(), UnitTypes.poly);
        var q = new Seq<BuildPlan>();
        q.add(new BuildPlan(30, 30, 0, Blocks.itemBridge, new Point2(3, 0)));
        q.add(new BuildPlan(33, 30, 0, Blocks.itemBridge, null));
        job.take(q);
        run(job, proc, 60 * 40, () -> allBuilt(job));
        for(int i = 0; i < 120 && ClientVars.configs.isEmpty(); i++){
            tick();
            if(i % 6 == 0) job.update(Team.sharded);
        }
        assertFalse(ClientVars.configs.isEmpty(), "конфиг моста ушёл в очередь (сервера в тесте нет, применить некому)");
        assertEquals(2, job.total());

        //игрок сносит мосты, не дожидаясь настройки; процессор в этот момент не тикает - гонки со старым кодом нет
        world.tile(30, 30).setAir();
        world.tile(33, 30).setAir();
        ClientVars.configs.clear();
        for(int i = 0; i < 200; i++){
            Time.update();
            if(i % 6 == 0) job.update(Team.sharded);
        }
        assertTrue(ClientVars.configs.isEmpty(), "снесённому блоку конфиг не шлём");
        assertEquals(0, job.total(), "настраивать нечего - схема отвязана");
    }

    //endregion

    //region Shift-постановка

    LogicBuild roleProcessor(int x, int y){
        var b = processor(x, y);
        b.code = ProcDriver.marker + AutoBuildRole.ID + "\nend\n";
        return b;
    }

    /** Игрок с юнитом и очередью стройки. */
    Player human(){
        Player p = Player.create();
        p.team(Team.sharded);
        p.add();
        Unit u = UnitTypes.alpha.create(Team.sharded);
        u.set(20 * tilesize, 20 * tilesize);
        u.add();
        p.unit(u);
        player = p;
        return p;
    }

    @Test
    void shiftSchematicGoesToRoleProcessor(){
        var proc = roleProcessor(5, 5);
        human();
        var sel = line(Blocks.conveyor, 30, 30, 4, 1);
        sel.add(new BuildPlan(40, 40)); //снос остаётся у игрока
        assertTrue(AutoBuildShift.engaged(sel));
        assertEquals(4, AutoBuildShift.claim(sel));
        assertEquals(1, sel.size, "в руках остался только снос");
        assertTrue(sel.first().breaking);
        var job = AutoBuildRole.job(proc);
        assertNotNull(job, "задание создано");
        assertEquals(4, job.total());
    }

    @Test
    void claimWritesProcessorCodeImmediately(){
        var proc = roleProcessor(5, 5);
        human();
        polys(2, 40 * tilesize, 40 * tilesize);
        tick(); //юниты попадают в данные команды только после тика
        ClientVars.configs.clear();
        assertEquals(4, AutoBuildShift.claim(line(Blocks.conveyor, 30, 30, 4, 1)));
        //запись уже в голове очереди конфигов, ждать скан драйвера не нужно
        assertEquals(1, ClientVars.configs.size(), "код процессора отправлен сразу");
        var req = (mindustry.client.utils.ConfigRequest)ClientVars.configs.peekFirst();
        assertEquals(proc.tileX(), req.x);
        assertEquals(proc.tileY(), req.y);
        //второй Shift-постановкой подряд тот же код не дублируется, пока первый не принят - но новая схема даёт новый код
        assertEquals(2, AutoBuildShift.claim(line(Blocks.conveyor, 30, 34, 2, 1)));
        assertEquals(2, ClientVars.configs.size());
    }

    @Test
    void takenSchematicIsBuiltByProcessor(){
        var proc = roleProcessor(5, 5);
        human();
        polys(2, 40 * tilesize, 40 * tilesize);
        var sel = line(Blocks.conveyor, 30, 30, 6, 1);
        assertEquals(6, AutoBuildShift.claim(sel));
        player = null; //у «локального» игрока движок лезет в control.input (его в тестах нет)
        var job = AutoBuildRole.job(proc);
        run(job, proc, 60 * 40, () -> allBuilt(job));
        assertTrue(allBuilt(job), "построено " + job.doneCount + "/" + job.total());
    }

    @Test
    void noRoleProcessorMeansNothingIsTaken(){
        processor(5, 5); //обычный процессор без маркера роли
        human();
        var sel = line(Blocks.conveyor, 30, 30, 3, 1);
        assertFalse(AutoBuildShift.engaged(sel));
        assertEquals(0, AutoBuildShift.claim(sel));
        assertEquals(3, sel.size, "планы остались у игрока (обычная автопостройка работает как раньше)");
    }

    @Test
    void otherRoleDoesNotCount(){
        var b = processor(5, 5);
        b.code = ProcDriver.marker + "ripple\nend\n";
        human();
        assertEquals(0, AutoBuildShift.claim(line(Blocks.conveyor, 30, 30, 3, 1)));
    }

    @Test
    void pausedJobAndDisabledSettingAreSkipped(){
        var proc = roleProcessor(5, 5);
        human();
        AutoBuildRole.jobOrCreate(proc).paused = true;
        assertEquals(0, AutoBuildShift.claim(line(Blocks.conveyor, 30, 30, 3, 1)), "на паузе - пропускаем");
        AutoBuildRole.job(proc).paused = false;
        Core.settings.put(AutoBuildShift.enabledKey, false);
        assertEquals(0, AutoBuildShift.claim(line(Blocks.conveyor, 30, 30, 3, 1)), "галочка снята");
        Core.settings.put(AutoBuildShift.enabledKey, true);
        assertEquals(3, AutoBuildShift.claim(line(Blocks.conveyor, 30, 30, 3, 1)));
    }

    @Test
    void nearestProcessorWinsWhenBothIdle(){
        var far = roleProcessor(5, 5);
        var near = roleProcessor(60, 60);
        human();
        assertEquals(2, AutoBuildShift.claim(line(Blocks.conveyor, 62, 62, 2, 1)));
        assertEquals(2, AutoBuildRole.job(near).total());
        assertNull(AutoBuildRole.job(far), "дальнему задание не создавали");
    }

    @Test
    void workingProcessorBeatsNearerIdleOne(){
        var busy = roleProcessor(5, 5);
        var idle = roleProcessor(60, 60);
        human();
        AutoBuildRole.jobOrCreate(busy).take(line(Blocks.conveyor, 10, 10, 3, 1));
        assertEquals(2, AutoBuildShift.claim(line(Blocks.conveyor, 62, 62, 2, 1)));
        assertEquals(5, AutoBuildRole.job(busy).total(), "схема не разваливается на два задания");
        assertNull(AutoBuildRole.job(idle));
    }

    @Test
    void lineConfirmTakesOnlyFreshPlans(){
        var proc = roleProcessor(5, 5);
        var p = human();
        var old = new BuildPlan(10, 10, 0, Blocks.duo);
        p.unit().plans.addLast(old);
        AutoBuildShift.syncKnown();

        var a = new BuildPlan(30, 30, 1, Blocks.conveyor);
        var b = new BuildPlan(31, 30, 1, Blocks.conveyor);
        p.unit().plans.addLast(a);
        p.unit().plans.addLast(b);
        assertEquals(2, AutoBuildShift.lineConfirmed(true));
        assertEquals(1, p.unit().plans.size, "в очереди игрока осталось только старое");
        assertSame(old, p.unit().plans.first());
        assertEquals(2, AutoBuildRole.job(proc).total());
    }

    @Test
    void lineConfirmWithoutShiftOnlyRemembersQueue(){
        var proc = roleProcessor(5, 5);
        var p = human();
        AutoBuildShift.syncKnown();
        p.unit().plans.addLast(new BuildPlan(30, 30, 1, Blocks.conveyor));
        assertEquals(0, AutoBuildShift.lineConfirmed(false));
        assertEquals(1, p.unit().plans.size, "без Shift очередь игрока не тронута");
        assertNull(AutoBuildRole.job(proc));
        //следующая постановка (уже со Shift) не заберёт то, что поставлено без него
        p.unit().plans.addLast(new BuildPlan(31, 30, 1, Blocks.conveyor));
        assertEquals(1, AutoBuildShift.lineConfirmed(true));
        assertEquals(1, p.unit().plans.size);
        assertEquals(30, p.unit().plans.first().x);
    }

    //endregion
}

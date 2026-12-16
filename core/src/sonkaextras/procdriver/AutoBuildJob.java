package sonkaextras.procdriver;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Задание автопостройки схемы (идея sonka): клиент - «мозг», процессор - «исполнитель», юниты-строители - «руки».
 * <p>
 * Зачем так: на сервере строить своим юнитом можно только то, что видит и успевает игрок, а процессор исполняется
 * НА СЕРВЕРЕ и командует любыми юнитами команды (`ucontrol build`, правило logicUnitBuild). Но в mlog нельзя
 * положить всю схему (лимит 1000 инструкций и 16 КБ конфига), поэтому клиент держит в процессоре только
 * «текущую пачку» планов и переписывает код по мере готовности (`ConfigRequest`, тот же канал и тот же бюджет,
 * что у остальных ролей ProcDriver).
 * <p>
 * Что делает код (см. {@link #code}):
 * <pre>
 *   [разметка, только если состав юнитов изменился: обходит юнитов кругом и ставит каждому флаг 1, 2, 3...]
 *   main: ubind @poly            // следующий юнит типа
 *         sensor f @unit @flag   // его номер (флаг юнита переживает перезапись кода)
 *         jump u0 equal f 1 ...  // у каждого номера своя цепочка планов
 *   u0:   для каждого плана цепочки:
 *          ucontrol getBlock x y t b f ; jump готово, если t == @блок (и поворот тот же)
 *          ucontrol approach x y R     ; ucontrol build x y @блок rot конфиг ; jump конец
 * </pre>
 * Почему флаг, а не id: в mlog у юнита нет id (`sensor @unit @id` пуст), а переменные процессора при перезаписи кода
 * сбрасываются. Флаг лежит на самом юните: клиент меняет пачки по номерам, и юнит не бросает начатое при каждой записи.
 * Цена - флаг юнитов этого типа занят заданием, пока оно работает.
 * <p>
 * Построенные планы проскакиваются сами, поэтому юнит не простаивает, пока клиент пишет следующую пачку.
 * Состояние живёт в МИРЕ (стоит блок или нет), а не в процессоре: потеря записи, смерть юнита или перезаход игрока
 * ничего не ломают - код просто доделывает свою пачку и продолжает жить без клиента.
 * <p>
 * Конфиги блоков, которые `ucontrol build` передать не умеет (всё, кроме предметов/блоков/юнитов: мосты, узлы,
 * сообщения, процессоры), клиент доставляет сам отдельным `ConfigRequest` после постройки и сверяет с миром.
 * <p>
 * Отвязка: построенный план считается сделанным НАВСЕГДА - если игрок потом снёс или переделал блок, задание его не
 * пересобирает (это не «авто-перестройка»). Когда все планы готовы и конфиги доставлены, задание забывает схему
 * ({@link #detach}), а юнитам один раз снимаются наши флаги и управление ({@link #release}); процессор остаётся с
 * заглушкой и ждёт следующей схемы.
 */
public final class AutoBuildJob{
    /** Потолок инструкций в коде (в движке 1000 - остаток на заголовок и запас). */
    public static final int MAX_INSTR = 900;
    /** Потолок планов на юнита в одной пачке. */
    public static final int MAX_PER_UNIT = 10;
    /** Потолок юнитов на одно задание (цепочка `jump ... equal f` стоит по инструкции на юнита). */
    public static final int MAX_UNITS = 16;
    /** Не переписывать код чаще: одна запись на пачку, а не на каждый построенный блок. */
    private static final float MIN_REWRITE_GAP = 90f;
    /** Зазор для срочной перезаписи (игрок снёс уже построенное, а оно ещё в коде): чем дольше ждём, тем вероятнее, что юнит успеет вернуть блок. */
    private static final float URGENT_REWRITE_GAP = 12f;
    /** Состав юнитов должен продержаться столько тиков, прежде чем из-за него переписываем код (юниты гибнут пачками). */
    private static final float UNITS_SETTLE = 60f;
    /** Как часто сверяем план с миром (тиков): тайлы дешёвые, но на тысячах планов это не нужно делать каждый скан. */
    private static final float REFRESH_TICKS = 20f;
    /** Юнит не продвинулся по головному плану столько тиков - план возвращается в общий котёл. */
    private static final float STALL_TICKS = 1200f;
    /** Столько раз план можно вернуть из-за застревания, потом он считается непостроимым. */
    private static final int MAX_STRIKES = 3;
    /** Сколько раз план может оказаться непоставимым (занято, чужая зона ядра), прежде чем его бросят. */
    private static final int MAX_INVALID = 8;
    private static final int MAX_CFG_TRIES = 4;
    /** Сколько тиков держим в процессоре код отвязки юнитов: запись доходит до сервера, и он успевает обойти юнитов не раз. */
    private static final float RELEASE_TICKS = 300f;

    /** Один план: блок, позиция, поворот, конфиг (как в BuildPlan) + состояние выполнения. */
    public static final class Plan{
        public final int x, y, rotation;
        public final Block block;
        public final Object config;
        public boolean done, failed, inCode;
        public int strikes, invalid;
        /** До этого тика (Time.time) план не берём в пачку: временно нельзя ставить / вернули за застревание. */
        public float blockedUntil;
        public int cfgTries;
        public float cfgAt = -1e9f;
        public boolean cfgOk;

        public Plan(int x, int y, int rotation, Block block, Object config){
            this.x = x;
            this.y = y;
            this.rotation = rotation & 3;
            this.block = block;
            this.config = config;
            this.cfgOk = config == null;
        }

        int key(){
            return Point2.pack(x, y);
        }

        /** Цена плана в инструкциях: getBlock, jump, [sensor, jump], approach, build, jump (метки не считаются). */
        public int cost(){
            return block.rotate ? 7 : 5;
        }
    }

    /** Пачка одной цепочки: юнит с флагом {@code index + 1} идёт по ней. Номер переживает смену состава юнитов. */
    public static final class Slot{
        public final int index;
        public final Seq<Plan> plans = new Seq<>();
        /** Сколько планов было в пачке при последней записи: от этого считается «пора дописывать». */
        int filled;
        Plan head;
        float headSince, headProgress = -2f;

        public Slot(int index){
            this.index = index;
        }

        public int remaining(){
            int n = 0;
            for(int i = 0; i < plans.size; i++){
                var p = plans.get(i);
                if(!p.done && !p.failed) n++;
            }
            return n;
        }
    }

    public final int procPos;
    public UnitType unitType;
    public final Seq<Plan> plans = new Seq<>();
    private final IntMap<Plan> byPos = new IntMap<>();
    public boolean paused;
    /** Всё построено и настроено (или осталось только брошенное): код процессора - заглушка `end`. */
    public boolean finished;

    final Seq<Slot> slots = new Seq<>();
    /** Последний решённый код; null = ещё не решали. */
    String code;
    private float lastRewrite = -1e9f, lastRefresh = -1e9f, unitsDiffSince = -1f;
    private boolean forceRewrite;
    private boolean urgentRewrite;
    /** До этого тика (Time.time) в процессоре код отвязки юнитов (см. {@link #release}); дальше - заглушка. */
    private float releaseUntil = -1e9f;
    private final IntSeq codeUnits = new IntSeq();
    /** Состав юнитов на момент последней разметки флагов: пока он тот же, разметку в код не кладём. */
    private final IntSeq initUnits = new IntSeq();

    //сводка для окна и роли
    public int doneCount, failedCount, cfgPending, cfgFailed, poolCount, inCodeCount, unitCount;
    /** Итоги последней отвязанной схемы (построено / брошено); -1 = отвязки ещё не было с последней {@link #take}. */
    public int lastDone = -1, lastFailed;
    public @Nullable Item starvedItem;
    public boolean tooSlow;

    public AutoBuildJob(int procPos, UnitType unitType){
        this.procPos = procPos;
        this.unitType = unitType;
    }

    //region план

    /** Берём ли мы этот план: стройки на удаление и пустые планы остаются игроку. */
    public static boolean takes(BuildPlan bp){
        return bp != null && !bp.breaking && bp.block != null;
    }

    /** Забрать планы (очередь игрока / схему): стройки на удаление не берём, на той же клетке побеждает последний план. */
    public int take(Iterable<BuildPlan> src){
        int n = 0;
        for(BuildPlan bp : src){
            if(!takes(bp)) continue;
            var p = new Plan(bp.x, bp.y, bp.rotation, bp.block, bp.config);
            var old = byPos.put(p.key(), p);
            if(old != null) plans.remove(old, true);
            plans.add(p);
            n++;
        }
        if(n > 0){
            finished = false;
            code = null;
            releaseUntil = -1e9f;
            lastDone = -1;
        }
        return n;
    }

    public void clear(){
        plans.clear();
        byPos.clear();
        slots.clear();
        initUnits.clear();
        code = null;
        finished = false;
        releaseUntil = -1e9f;
        lastDone = -1;
        doneCount = failedCount = cfgPending = cfgFailed = poolCount = inCodeCount = 0;
        starvedItem = null;
    }

    public void setType(UnitType type){
        if(type == unitType) return;
        unitType = type;
        slots.clear();
        initUnits.clear();
        code = null;
        finished = false;
        releaseUntil = -1e9f;
    }

    public int total(){
        return plans.size;
    }

    //endregion
    //region мир

    /** План уже стоит в мире как надо: тот же блок на этой клетке (центр), своей команды, поворот совпал. */
    public static boolean built(Plan p, Team team){
        Tile t = world.tile(p.x, p.y);
        if(t == null) return false;
        var b = t.build;
        if(b == null || b.team != team || b.block != p.block || b.tile != t) return false;
        return !p.block.rotate || b.rotation == p.rotation;
    }

    /** Можно ли сейчас вообще поставить блок сюда (так же проверяет и строитель юнита). */
    static boolean placeable(Plan p, Team team){
        return Build.validPlaceIgnoreUnits(p.block, team, p.x, p.y, p.rotation, true, false)
            && Build.validPlaceCoreRange(p.block, team, p.x, p.y);
    }

    /** Свободные юниты нужного типа: не под игроком, живые, отсортированы по id (по порядку и считаются цепочки). */
    public Seq<Unit> freeUnits(Team team){
        var out = new Seq<Unit>();
        var list = team.data().unitCache(unitType);
        if(list != null){
            for(int i = 0; i < list.size; i++){
                var u = list.get(i);
                if(u == null || !u.isValid() || u.team != team || u.isPlayer()) continue;
                if(!u.type.logicControllable || !u.canBuild()) continue;
                out.add(u);
            }
        }
        out.sort(u -> u.id);
        if(out.size > MAX_UNITS) out.truncate(MAX_UNITS);
        return out;
    }

    /** Первый предмет, которого в ядре нет совсем: стройка без него не идёт, и это не вина плана. */
    private @Nullable Item starved(Plan p, Team team){
        var core = team.core();
        if(core == null || state.rules.infiniteResources || team.rules().infiniteResources) return null;
        for(var s : p.block.requirements){
            if(!core.items.has(s.item, 1)) return s.item;
        }
        return null;
    }

    private void refreshDone(Team team){
        int done = 0, failed = 0, pool = 0, inCode = 0;
        for(int i = 0; i < plans.size; i++){
            var p = plans.get(i);
            if(!p.done && built(p, team)) p.done = true;
            //построенное остаётся сделанным, даже если игрок потом его снёс: заново не строим. Но если план ещё сидит в
            //коде процессора, юнит пересобрал бы блок по `getBlock` - просим переписать пачку без него
            else if(p.done && p.inCode && !built(p, team)){
                forceRewrite = true;
                urgentRewrite = true;
            }
            if(p.done) done++;
            else if(p.failed) failed++;
            else{
                if(p.inCode) inCode++;
                else pool++;
            }
        }
        doneCount = done;
        failedCount = failed;
        poolCount = pool;
        inCodeCount = inCode;
    }

    /**
     * Доставка конфигов, которые не уместились в `ucontrol build`: после постройки сверяем конфиг здания с планом и
     * при расхождении шлём `ConfigRequest` (по общему бюджету ProcDriver). Расхождение, которое не лечится
     * {@link #MAX_CFG_TRIES} попыток (например, у блока config() другого вида), бросаем: не жжём лимит сервера.
     */
    private void configPass(Team team){
        cfgPending = 0;
        cfgFailed = 0;
        int sent = 0;
        boolean budget = true;
        for(int i = 0; i < plans.size; i++){
            var p = plans.get(i);
            if(!p.done || p.cfgOk) continue;
            //блок снесён или заменён другим (игрок переделал): настраивать нечего, чужому блоку конфиг не шлём
            if(!built(p, team)){
                p.cfgOk = true;
                continue;
            }
            var b = world.tile(p.x, p.y).build;
            if(sameConfig(b.config(), p.config)){
                p.cfgOk = true;
                continue;
            }
            if(p.cfgTries >= MAX_CFG_TRIES){
                cfgFailed++;
                continue;
            }
            cfgPending++;
            if(!budget || sent >= 2 || Time.time - p.cfgAt < 120f * (1 + p.cfgTries)) continue;
            if(!ProcDriver.tryConfig(b, p.config)){
                budget = false;
                continue;
            }
            p.cfgTries++;
            p.cfgAt = Time.time;
            sent++;
        }
    }

    /** Сравнение конфигов: массивы по содержимому, наборы точек без учёта порядка (у узла питания он не гарантирован). */
    public static boolean sameConfig(@Nullable Object a, @Nullable Object b){
        if(a == null || b == null) return a == b;
        if(a instanceof byte[] x && b instanceof byte[] y) return Arrays.equals(x, y);
        if(a instanceof int[] x && b instanceof int[] y) return Arrays.equals(x, y);
        if(a instanceof Point2[] x && b instanceof Point2[] y){
            if(x.length != y.length) return false;
            for(var p : x){
                boolean found = false;
                for(var q : y) if(p.equals(q)){ found = true; break; }
                if(!found) return false;
            }
            return true;
        }
        return a.equals(b);
    }

    //endregion
    //region решение

    /**
     * Один шаг задания: сверка с миром, доставка конфигов, и если пора - новый код.
     * @return код процессора (всегда тот же объект, пока пачку не пора менять)
     */
    public String update(Team team){
        if(paused || qol.core.UnitAutomation.paused()) return idle(); // общий выключатель юнит-автоматики
        float now = Time.time;

        if(now - lastRefresh >= REFRESH_TICKS){
            lastRefresh = now;
            refreshDone(team);
            configPass(team);
        }

        //срочная проверка на каждом проходе (не раз в REFRESH_TICKS): игрок снёс построенное, а оно ещё сидит в коде
        //процессора - до перезаписи юнит успел бы вернуть блок на место
        if(!urgentRewrite){
            for(int i = 0; i < plans.size; i++){
                var p = plans.get(i);
                if(p.done && p.inCode && !built(p, team)){
                    forceRewrite = true;
                    urgentRewrite = true;
                    break;
                }
            }
        }

        boolean allSettled = plans.isEmpty() || doneCount + failedCount >= plans.size;
        if(allSettled){
            finished = true;
            slots.clear();
            starvedItem = null;
            //отвязка от схемы: настройки блоков доставлены (или доставлять уже нечего) - забываем планы
            if(!plans.isEmpty() && cfgPending == 0) detach();
            //юниты ещё несут наши флаги: один раз снимаем их и управление, потом заглушка
            if(!initUnits.isEmpty()){
                initUnits.clear();
                releaseUntil = now + RELEASE_TICKS;
                code = release(unitType);
            }
            if(releaseUntil > now && code != null) return code;
            code = idle();
            return code;
        }
        finished = false;

        var units = freeUnits(team);
        unitCount = units.size;
        if(units.isEmpty()){
            //юнитов нет: код не трогаем (вдруг вернутся), роль покажет причину
            return code != null ? code : idle();
        }

        detectStalls(team, now);

        if(shouldRewrite(units, now)){
            rewrite(units, team, now);
        }
        return code;
    }

    /**
     * Забыть схему: юниты больше с ней не связаны, и если игрок её снесёт, заново её никто не построит. Итоги остаются
     * только для окна роли.
     */
    private void detach(){
        lastDone = doneCount;
        lastFailed = failedCount;
        plans.clear();
        byPos.clear();
        doneCount = failedCount = poolCount = inCodeCount = 0;
    }

    /** Заглушка: процессор ничего не делает (юниты через 10 с вернутся к своему обычному ИИ). */
    public static String idle(){
        return ProcDriver.marker + AutoBuildRole.ID + "\nend\n";
    }

    private void detectStalls(Team team, float now){
        starvedItem = null;
        for(var s : slots){
            Plan head = null;
            for(int i = 0; i < s.plans.size; i++){
                var p = s.plans.get(i);
                if(!p.done && !p.failed){ head = p; break; }
            }
            if(head == null){
                s.head = null;
                continue;
            }
            float progress = progressOf(head);
            if(s.head != head || progress != s.headProgress){
                s.head = head;
                s.headProgress = progress;
                s.headSince = now;
                continue;
            }
            var missing = starved(head, team);
            if(missing != null){
                //нет ресурсов в ядре: ждём, штрафовать план не за что
                starvedItem = missing;
                s.headSince = now;
                continue;
            }
            if(now - s.headSince >= STALL_TICKS){
                head.strikes++;
                if(head.strikes >= MAX_STRIKES) head.failed = true;
                head.blockedUntil = now + STALL_TICKS;
                s.head = null;
                forceRewrite = true;
            }
        }
    }

    /** Прогресс стройки на клетке плана: по нему видно, что юнит работает (иначе он застрял / не долетел). */
    private static float progressOf(Plan p){
        Tile t = world.tile(p.x, p.y);
        if(t != null && t.build instanceof ConstructBuild cb && cb.current == p.block) return cb.progress;
        return -1f;
    }

    private boolean shouldRewrite(Seq<Unit> units, float now){
        if(code == null) return true;
        if(now - lastRewrite < (urgentRewrite ? URGENT_REWRITE_GAP : MIN_REWRITE_GAP)) return false;
        if(forceRewrite || code.equals(idle())) return true;

        if(!sameUnits(units)){
            if(unitsDiffSince < 0f) unitsDiffSince = now;
            return now - unitsDiffSince >= UNITS_SETTLE;
        }
        unitsDiffSince = -1f;

        boolean pool = poolCount > 0;
        boolean anyWork = false;
        for(var s : slots){
            int rem = s.remaining();
            if(rem > 0) anyWork = true;
            if(pool && rem <= Math.max(1, s.filled / 3)) return true;
        }
        //пачки пусты, а планы ещё остались (например, вернулись из-за застревания)
        return !anyWork && pool;
    }

    private boolean sameUnits(Seq<Unit> units){
        return sameIds(units, codeUnits);
    }

    private static boolean sameIds(Seq<Unit> units, IntSeq ids){
        if(units.size != ids.size) return false;
        for(int i = 0; i < units.size; i++){
            if(units.get(i).id != ids.get(i)) return false;
        }
        return true;
    }

    /**
     * Новая пачка. Незаконченные планы юнита остаются у него в прежнем порядке (то, что он строит сейчас, - первым:
     * иначе он бросал бы начатое). Освободившееся место заполняется по кругу из общего котла: первым у каждого юнита
     * берётся самый ранний план очереди (приоритет игрока), следующие - ближайшие к предыдущему (меньше летать).
     */
    private void rewrite(Seq<Unit> units, Team team, float now){
        forceRewrite = false;
        urgentRewrite = false;
        unitsDiffSince = -1f;
        var old = new IntMap<Slot>();
        for(var s : slots) old.put(s.index, s);

        slots.clear();
        codeUnits.clear();
        for(var p : plans) p.inCode = false;
        for(int k = 0; k < units.size; k++){
            var u = units.get(k);
            var s = new Slot(k);
            var o = old.get(k);
            if(o != null){
                for(var p : o.plans){
                    if(!p.done && !p.failed && p.blockedUntil <= now && !p.inCode){
                        s.plans.add(p);
                        p.inCode = true;
                    }
                }
            }
            slots.add(s);
            codeUnits.add(u.id);
        }

        var pool = new Seq<Plan>();
        for(var p : plans){
            if(!p.done && !p.failed && !p.inCode && p.blockedUntil <= now) pool.add(p);
        }

        //бюджет инструкций: заголовок (с разметкой на случай, если понадобится) + по цепочке (jump + выход) + планы
        int budget = MAX_INSTR - HEADER - INIT - slots.size * (unitType.canBoost ? 3 : 2);
        for(var s : slots) for(var p : s.plans) budget -= p.cost();

        boolean progress = true;
        while(progress && !pool.isEmpty()){
            progress = false;
            //по кругу, начиная с самых коротких пачек
            var order = slots.copy().sort(s -> s.plans.size);
            for(var s : order){
                if(s.plans.size >= MAX_PER_UNIT || pool.isEmpty()) continue;
                Plan pick = null;
                while(!pool.isEmpty() && pick == null){
                    int idx = 0;
                    if(!s.plans.isEmpty()){
                        var last = s.plans.peek();
                        float best = Float.MAX_VALUE;
                        for(int i = 0; i < pool.size; i++){
                            var c = pool.get(i);
                            float d = Mathf.dst2(c.x, c.y, last.x, last.y);
                            if(d < best){
                                best = d;
                                idx = i;
                            }
                        }
                    }
                    var c = pool.get(idx);
                    pool.remove(idx);
                    if(c.cost() > budget){
                        //не влезает: пачка полная по инструкциям
                        pick = null;
                        pool.add(c);
                        break;
                    }
                    if(!usable(c, team, now)){
                        continue;
                    }
                    pick = c;
                }
                if(pick == null) continue;
                s.plans.add(pick);
                pick.inCode = true;
                budget -= pick.cost();
                progress = true;
            }
        }
        for(var s : slots) s.filled = s.plans.size;

        //флаги юнитов ставит процессор при разметке; нужна она, только когда состав юнитов не тот, что при прошлой
        boolean init = !sameIds(units, initUnits);
        if(init){
            initUnits.clear();
            initUnits.addAll(codeUnits);
        }

        lastRewrite = now;
        code = code(unitType, slots, init);
    }

    /** Годится ли план для пачки прямо сейчас; негодный временно откладывается, а безнадёжный бросается. */
    private boolean usable(Plan p, Team team, float now){
        if(!p.block.unlockedNow() || !p.block.canBeBuilt()){
            p.failed = true;
            return false;
        }
        if(!placeable(p, team)){
            if(++p.invalid >= MAX_INVALID) p.failed = true;
            p.blockedUntil = now + 300f;
            return false;
        }
        //юнит команды на месте блока (наземный): ждём, пока уйдёт; штрафа нет
        if(!Build.validPlaceUnit(p.block, p.x, p.y)){
            p.blockedUntil = now + 120f;
            return false;
        }
        return true;
    }

    //endregion
    //region код

    /** Служебные инструкции без планов и цепочек: ubind, jump пусто, sensor, jump выход, jump в начало. */
    public static final int HEADER = 5;
    /** Инструкции разметки флагов (см. {@link #code(UnitType, Seq, boolean)}). */
    public static final int INIT = 14;
    /** Разметка бросает обход, если за столько шагов не встретила первого юнита (он умер на обходе). */
    private static final int INIT_MAX_STEPS = 64;

    public static String code(UnitType type, Seq<Slot> slots){
        return code(type, slots, false);
    }

    /**
     * Код процессора по готовым пачкам. Чистая функция (мира не касается): тот же набор = та же строка, поэтому
     * драйвер не переписывает процессор зря. Метки: `main` - начало круга, `u<k>` - начало цепочки,
     * `s<k>_<i>` - «этот план готов», `b<k>_<i>` - «строить» (только у блоков с поворотом), `e` - конец круга.
     * @param init класть ли в начало разметку: обход всех юнитов типа, который выдаёт им флаги 1, 2, 3... (номер цепочки)
     */
    public static String code(UnitType type, Seq<Slot> slots, boolean init){
        var sb = new StringBuilder(ProcDriver.marker).append(AutoBuildRole.ID).append('\n');
        var used = new Seq<Slot>();
        for(var s : slots) if(!s.plans.isEmpty()) used.add(s);
        if(used.isEmpty()) return idle();

        //радиус подлёта: половина дальности стройки - getBlock (дальность стройки) и сама стройка точно достают
        int approach = Math.max(3, Math.round(type.buildRange / tilesize * 0.5f));

        if(init){
            //Круг по юнитам заканчивается, когда ubind вернул первого снова. Номер расходуется, только если флаг
            //встал (юнит под игроком или чужим процессором флаг не примет - его пропускаем, номера не теряем).
            sb.append("ubind @").append(type.name).append('\n');
            sb.append("jump main equal @unit null\n");
            sb.append("set first @unit\n");
            sb.append("set i 1\n");
            sb.append("set j 0\n");
            sb.append("init:\n");
            sb.append("ucontrol flag i 0 0 0 0\n");
            sb.append("sensor f @unit @flag\n");
            sb.append("jump init2 notEqual f i\n");
            sb.append("op add i i 1\n");
            sb.append("init2:\n");
            sb.append("op add j j 1\n");
            sb.append("ubind @").append(type.name).append('\n');
            sb.append("jump main equal @unit first\n");
            sb.append("jump main greaterThan j ").append(INIT_MAX_STEPS).append('\n');
            sb.append("jump init always 0 0\n");
        }

        sb.append("main:\n");
        sb.append("ubind @").append(type.name).append('\n');
        sb.append("jump e equal @unit null\n");
        sb.append("sensor f @unit @flag\n");
        for(var s : used){
            sb.append("jump u").append(s.index).append(" equal f ").append(s.index + 1).append('\n');
        }
        sb.append("jump e always 0 0\n");

        for(var s : used){
            int k = s.index;
            sb.append('u').append(k).append(":\n");
            if(type.canBoost) sb.append("ucontrol boost 1 0 0 0 0\n");
            var list = s.plans;
            for(int i = 0; i < list.size; i++){
                var p = list.get(i);
                String skip = "s" + k + "_" + i;
                sb.append("ucontrol getBlock ").append(p.x).append(' ').append(p.y).append(" t b f\n");
                if(p.block.rotate){
                    //готов = тот же блок И тот же поворот. Поворот читаем только у стоящего там нужного блока (иначе b
                    //пуст, а null в числовом сравнении = 0 и ложно «совпал» бы с поворотом 0)
                    String build = "b" + k + "_" + i;
                    sb.append("jump ").append(build).append(" notEqual t @").append(p.block.name).append('\n');
                    sb.append("sensor r b @rotation\n");
                    sb.append("jump ").append(skip).append(" equal r ").append(p.rotation).append('\n');
                    sb.append(build).append(":\n");
                }else{
                    sb.append("jump ").append(skip).append(" equal t @").append(p.block.name).append('\n');
                }
                sb.append("ucontrol approach ").append(p.x).append(' ').append(p.y).append(' ').append(approach).append(" 0 0\n");
                sb.append("ucontrol build ").append(p.x).append(' ').append(p.y).append(" @").append(p.block.name)
                    .append(' ').append(p.rotation).append(' ').append(conf(p.config)).append('\n');
                sb.append("jump e always 0 0\n");
                sb.append(skip).append(":\n");
            }
            sb.append("jump e always 0 0\n");
        }
        //в начало круга прыгаем сами: падение с конца кода вернуло бы нас к разметке
        sb.append("e:\njump main always 0 0\n");
        return sb.toString();
    }

    /**
     * Код отвязки юнитов: обходит юнитов типа кругом и тем, кому мы выдали флаг (номер цепочки), обнуляет флаг и
     * возвращает юнита его обычному ИИ (`ucontrol unbind`). Без флага юнит не наш - его не трогаем.
     * Круг заканчивается, когда ubind вернул первого снова (или после {@link #INIT_MAX_STEPS} шагов).
     */
    public static String release(UnitType type){
        var sb = new StringBuilder(ProcDriver.marker).append(AutoBuildRole.ID).append('\n');
        sb.append("ubind @").append(type.name).append('\n');
        sb.append("jump fin equal @unit null\n");
        sb.append("set first @unit\n");
        sb.append("set j 0\n");
        sb.append("rel:\n");
        sb.append("sensor f @unit @flag\n");
        sb.append("jump nxt equal f 0\n");
        sb.append("ucontrol flag 0 0 0 0 0\n");
        sb.append("ucontrol unbind 0 0 0 0 0\n");
        sb.append("nxt:\n");
        sb.append("op add j j 1\n");
        sb.append("ubind @").append(type.name).append('\n');
        sb.append("jump fin equal @unit first\n");
        sb.append("jump fin greaterThan j ").append(INIT_MAX_STEPS).append('\n');
        sb.append("jump rel always 0 0\n");
        sb.append("fin:\nend\n");
        return sb.toString();
    }

    /** Конфиг, который умеет принять `ucontrol build` (контент); остальное доставит клиент. */
    static String conf(@Nullable Object c){
        if(c instanceof Item i) return "@" + i.name;
        if(c instanceof Liquid l) return "@" + l.name;
        if(c instanceof Block b) return "@" + b.name;
        if(c instanceof UnitType u) return "@" + u.name;
        return "null";
    }

    /** Число инструкций в коде (для проверок и предупреждения «процессор слишком медленный»). */
    public static int instructions(Seq<Slot> slots, UnitType type){
        return instructions(slots, type, false);
    }

    public static int instructions(Seq<Slot> slots, UnitType type, boolean init){
        int n = HEADER + (init ? INIT : 0);
        for(var s : slots){
            if(s.plans.isEmpty()) continue;
            n += 2 + (type.canBoost ? 1 : 0);
            for(var p : s.plans) n += p.cost();
        }
        return n;
    }

    /**
     * Сколько тиков занимает один круг по всем юнитам при {@code ipt} инструкций в тик. Юнит выпадает из-под
     * контроля через 10 с после последней команды, поэтому круг должен быть заметно короче: считаем худший случай
     * (на каждой итерации проходятся все планы пачки).
     */
    public float passTicks(int ipt){
        if(slots.isEmpty()) return 0f;
        int worst = 0;
        for(var s : slots){
            int c = 3 + slots.size;
            for(var p : s.plans) c += p.cost();
            worst = Math.max(worst, c);
        }
        return slots.size * (float)worst / Math.max(1, ipt);
    }

    //endregion

    /** Сводка для окна роли (уже локализована). */
    public String statusText(){
        int total = plans.size;
        if(total == 0){
            if(lastDone < 0) return Core.bundle.get("client.sonka.autobuild.st.empty");
            return Core.bundle.format("client.sonka.autobuild.st.detached", lastDone, lastFailed);
        }
        if(paused) return Core.bundle.format("client.sonka.autobuild.st.paused", doneCount, total);
        var sb = new StringBuilder();
        if(finished){
            sb.append(Core.bundle.format("client.sonka.autobuild.st.done", doneCount, failedCount));
        }else{
            sb.append(Core.bundle.format("client.sonka.autobuild.st.work", doneCount, total, total == 0 ? 0 : Math.round(100f * doneCount / total),
                unitCount, unitType.localizedName, inCodeCount, failedCount));
            if(unitCount == 0) sb.append('\n').append(Core.bundle.format("client.sonka.autobuild.st.nounits", unitType.localizedName));
            if(starvedItem != null) sb.append('\n').append(Core.bundle.format("client.sonka.autobuild.st.starved", starvedItem.localizedName));
        }
        if(cfgPending > 0) sb.append('\n').append(Core.bundle.format("client.sonka.autobuild.st.config", cfgPending));
        if(cfgFailed > 0) sb.append('\n').append(Core.bundle.format("client.sonka.autobuild.st.cfgfail", cfgFailed));
        if(tooSlow) sb.append('\n').append(Core.bundle.get("client.sonka.autobuild.st.slow"));
        return sb.toString();
    }
}

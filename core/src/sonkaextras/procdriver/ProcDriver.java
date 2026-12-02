package sonkaextras.procdriver;

import arc.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.client.*;
import mindustry.client.utils.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.Turret;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.units.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * Клиент как «мозг», процессор как «исполнитель» (идея sonka, 2026-11-16).
 * <p>
 * Раз в {@link #SCAN_TICKS} тиков драйвер:
 * 1) находит процессоры СВОЕЙ команды, чей код начинается с маркера {@code # sonka:<роль>};
 * 2) просит роль сгенерировать актуальный код (роль смотрит на мир: вражеские турели, юниты,
 *    ремонтные турели) и, ЕСЛИ код отличается от того, что в процессоре, ставит запись в очередь
 *    конфигов клиента.
 * <p>
 * Почему не «умный» mlog: radar/uradar не умеют «не стрелять по юнитам рядом с ремонтной
 * турелью» или «только по заряженным турелям», а клиент видит всё (ammo/power вражеских
 * турелей синхронизируются: Turret.sync=true). Поэтому логику держим в клиенте, а в
 * процессор отправляем только готовые `control shoot ...`.
 * <p>
 * Лимит: на сервере ~25 конфигов за 7 с на ВСЕХ (общая очередь {@link ClientVars#configs}), поэтому
 * - пишем только при изменении (роли детерминированы и с гистерезисом - см. ForeshadowRole);
 * - обычные записи тратят «бюджет» (токены; на сервере ~40% лимита, в одиночной/своём хосте - без ограничений);
 * - СРОЧНАЯ запись («замолчать»: код перестаёт стрелять по цели, которой стрелять нельзя) идёт в начало очереди,
 *   может уйти в небольшой «долг» по бюджету и повторяется быстро: именно задержка такой записи раньше
 *   давала выстрелы по вылеченным юнитам (старый код продолжал «держать» цель, пока запись ждала очередь).
 */
public final class ProcDriver{
    public static final String enabledKey = "sonka-procdriver";
    /** Префикс маркера в первой строке кода. */
    public static final String marker = "# sonka:";

    /**
     * Интервал скана. Был 20 тиков: за это время вражеский юнит успевал въехать в зону ремонта, а Рябь/Знамение -
     * «проснуться» после смены обстановки (в сумме с очередью - до секунды). 6 тиков = 10 раз в секунду; скан дешёвый
     * (списки индексатора + пара циклов), а лишних записей он не порождает - пишем только при изменении кода.
     */
    private static final float SCAN_TICKS = 6f;
    /** Обычных записей за скан (срочные - вне этого лимита, но не больше {@link #MAX_URGENT_PER_SCAN}). */
    private static final int MAX_WRITES_PER_SCAN = 2;
    private static final int MAX_URGENT_PER_SCAN = 4;
    /** Очередь конфигов: обычные записи не лезут, если там уже столько запросов (срочным это не мешает). */
    private static final int QUEUE_LIMIT = 4;
    /** Если записанный код так и не появился в процессоре (запись потерялась) - повторяем через столько тиков. */
    private static final float RETRY_TICKS = 120f;
    /** Для срочной записи («замолчать») повтор в 3 раза быстрее: каждая лишняя секунда - это возможный выстрел по вылеченному юниту. */
    private static final float RETRY_URGENT_TICKS = 40f;
    /** Доля серверного лимита конфигов, которую драйвер может тратить в устойчивом режиме; остальное - игроку и другим фичам клиента. */
    private static final float BUDGET_SHARE = 0.4f;
    /** Насколько срочные записи могут уйти в минус по бюджету (сервер всё равно примет запас: лимит у него окном). */
    private static final float URGENT_DEBT = 4f;

    private static final Seq<ProcRole> roles = Seq.with(new RippleRole(), new ForeshadowRole(), new AutoBuildRole());
    private static final Block[] processorBlocks = {Blocks.microProcessor, Blocks.logicProcessor, Blocks.hyperProcessor};

    /** Последний код, отправленный в процессор (ключ = позиция), и когда: защита от повторной отправки, пока не пришёл ответ сервера. */
    private static final IntMap<String> sentCode = new IntMap<>();
    private static final IntFloatMap sentAt = new IntFloatMap();
    private static final Scan scan = new Scan();
    /** Что роль решила в последний скан (ключ = позиция процессора): показывается в окне роли, чтобы было видно, ПОЧЕМУ турель молчит. */
    private static final IntMap<String> statuses = new IntMap<>();
    /** Почему драйвер пропустил последний скан (очередь/лимит сервера); пусто = работает. */
    private static String note = "";
    private static float timer;
    private static int rr; //round-robin по процессорам, чтобы один не голодал другие
    /** Токены бюджета записей (только на сервере; в своей игре лимита нет). */
    private static float tokens = 1e9f;

    private ProcDriver(){}

    /** Вызывается из Main.kt (только слушатели, как у остальных sonkaextras). */
    public static void init(){
        Events.run(Trigger.update, ProcDriver::update);
        AutoBuildShift.init();
        Events.on(WorldLoadEvent.class, e -> {
            sentCode.clear();
            sentAt.clear();
            statuses.clear();
            scan.reset();
            tokens = burst();
            note = "";
            for(var r : roles) if(r instanceof Resettable x) x.reset();
        });
    }

    /** Роли с собственным состоянием (гистерезис целей) сбрасываются при смене мира. */
    public interface Resettable{ void reset(); }

    public static boolean enabled(){
        return Core.settings.getBool(enabledKey, true);
    }

    public static Seq<ProcRole> roles(){
        return roles;
    }

    /** Процессоры команды, которым назначена эта роль (по маркеру в коде). */
    public static Seq<LogicBuild> withRole(Team team, String roleId){
        var out = new Seq<LogicBuild>();
        for(Block b : processorBlocks){
            var list = team.data().getBuildings(b);
            for(int i = 0; i < list.size; i++){
                //get(i), а не items[i]: у Seq из team.data() массив Object[], прямое обращение к items[] даёт ClassCastException
                if(!(list.get(i) instanceof LogicBuild p) || !p.isValid()) continue;
                var r = roleOf(p.code);
                if(r != null && r.id().equals(roleId)) out.add(p);
            }
        }
        return out;
    }

    public static @Nullable ProcRole roleOf(String code){
        if(code == null || !code.startsWith(marker)) return null;
        int end = code.indexOf('\n');
        String id = code.substring(marker.length(), end < 0 ? code.length() : end).trim();
        return roles.find(r -> r.id().equals(id));
    }

    /**
     * Назначить процессору роль (кнопка в окне процессора). Раньше писалась заглушка с маркером, а настоящий код
     * приходил со следующим сканом (+ ещё одна запись и круг через сервер) - отсюда «Рябь включается не сразу».
     * Теперь роль сразу генерирует полный код по текущему миру; заглушка - только если роли пока писать нечего
     * (нет привязанных турелей).
     */
    public static void assign(LogicBuild proc, ProcRole role){
        String code = marker + role.id() + "\nend\n";
        try{
            scan.refresh(proc.team);
            String full = role.generate(proc, proc.links, scan);
            if(full != null) code = full;
        }catch(Throwable e){
            Log.err("ProcDriver.assign: роль не смогла сгенерировать код сразу, пишу заглушку", e);
        }
        ClientVars.configs.addFirst(new ConfigRequest(proc, LogicBlock.compress(code, proc.relativeConnections())));
    }

    /**
     * Записать код роли в процессор НЕМЕДЛЕННО, не дожидаясь очередного скана (до 6 тиков) и очереди обычных записей:
     * запись встаёт в голову очереди конфигов. Для действий игрока вроде Shift-постановки схемы - пусть юниты берутся
     * за дело сразу. Если сейчас нельзя (роль ничего не пишет / тот же код уже в пути / исчерпан лимит сервера),
     * ничего не делает - обычный скан доделает.
     * @return true, если запись поставлена в очередь
     */
    public static boolean writeNow(LogicBuild proc){
        if(!enabled() || proc == null || !proc.isValid()) return false;
        var role = roleOf(proc.code);
        if(role == null) return false;
        //срочный запрос игрока может уйти в небольшой долг по бюджету (как «замолчать»), но не больше
        if(net.client() && tokens < -URGENT_DEBT) return false;
        try{
            String want = role.generate(proc, proc.links, scan);
            int key = proc.pos();
            if(want == null || want.equals(proc.code) || want.equals(sentCode.get(key))) return false;
            ClientVars.configs.addFirst(new ConfigRequest(proc, LogicBlock.compress(want, proc.relativeConnections())));
            tokens -= 1f;
            sentCode.put(key, want);
            sentAt.put(key, Time.time);
            return true;
        }catch(Throwable e){
            Log.err("ProcDriver.writeNow: роль не смогла сгенерировать код, оставляю скану", e);
            return false;
        }
    }

    /** Снять роль: процессор получает `end`, турели через 2 с возвращаются к обычному автоприцелу. */
    public static void release(LogicBuild proc){
        ClientVars.configs.add(new ConfigRequest(proc, LogicBlock.compress("end\n", proc.relativeConnections())));
    }

    /** Роль сообщает, что решила для этого процессора (строка уже локализована). */
    public static void status(LogicBuild proc, String text){
        statuses.put(proc.pos(), text);
    }

    /** Текст для окна роли: решение роли + причина паузы драйвера, если она есть. */
    public static String statusText(LogicBuild proc){
        String s = statuses.get(proc.pos(), Core.bundle.get("client.sonka.procdriver.st.none"));
        return note.isEmpty() ? s : s + "\n" + note;
    }

    /**
     * Запись конфига здания по просьбе роли (автопостройка доставляет конфиги построенных блоков): те же правила,
     * что у записей кода, но строже - код процессора важнее, поэтому в очереди оставляем место и ему.
     * @return false, если сейчас нельзя (очередь / бюджет / лимит сервера): роль попробует на следующем проходе
     */
    public static boolean tryConfig(Building build, Object value){
        if(ClientVars.configs.size() >= QUEUE_LIMIT - 1) return false;
        if(net.client() && (tokens < 2f || ClientVars.ratelimitRemaining < ClientVars.ratelimitMax / 2)) return false;
        ClientVars.configs.add(new ConfigRequest(build, value));
        tokens -= 1f;
        return true;
    }

    /** Токены бюджета записей: ёмкость и скорость пополнения считаются от лимита сервера (ratelimitMax за окно ratelimitSeconds). */
    private static float burst(){
        return Math.max(4f, ClientVars.ratelimitMax * BUDGET_SHARE);
    }

    private static void update(){
        if(state.isMenu() || state.isPaused() || player == null || !enabled()) return;

        //бюджет копится каждый кадр, а не раз в скан: иначе он зависел бы от частоты сканов
        if(net.client()){
            tokens = Math.min(burst(), tokens + Time.delta * burst() / (Math.max(1f, ClientVars.ratelimitSeconds) * 60f));
        }else{
            tokens = burst(); //своя игра / хост: лимита нет
        }

        if((timer += Time.delta) < SCAN_TICKS) return;
        timer = 0f;

        var team = player.team();
        //собираем управляемые процессоры; снимок мира делаем только если они есть
        Seq<LogicBuild> managed = null;
        for(Block b : processorBlocks){
            var list = team.data().getBuildings(b);
            for(int i = 0; i < list.size; i++){
                //get(i), а не items[i]: у Seq из team.data() массив Object[], прямое обращение к items[] даёт ClassCastException
                if(!(list.get(i) instanceof LogicBuild p) || p.code == null || !p.code.startsWith(marker)) continue;
                if(managed == null) managed = new Seq<>();
                managed.add(p);
            }
        }
        if(managed == null){
            note = "";
            return;
        }

        scan.refresh(team);
        //причина, по которой записи пропущены, показывается в окне роли; пусто = всё в порядке
        String skipped = "";
        int normal = 0, urgentN = 0;
        for(int n = 0; n < managed.size; n++){
            var p = managed.get((rr + n) % managed.size);
            var role = roleOf(p.code);
            if(role == null) continue;

            String want = role.generate(p, p.links, scan);
            int key = p.pos();
            if(want == null || want.equals(p.code)){
                sentCode.remove(key);
                continue;
            }

            //срочная запись = код перестаёт стрелять по тому, по чему стрелял («замолчать»): ждать её нельзя
            boolean urgent = urgent(p.code, want);
            float retry = urgent ? RETRY_URGENT_TICKS : RETRY_TICKS;
            //уже отправляли именно это и ждём, пока сервер вернёт - не дублируем (но срочное повторяем быстро)
            if(want.equals(sentCode.get(key)) && Time.time - sentAt.get(key, -1e9f) < retry) continue;

            if(urgent){
                if(urgentN >= MAX_URGENT_PER_SCAN) continue;
                if(net.client() && tokens < -URGENT_DEBT){
                    skipped = Core.bundle.get("client.sonka.procdriver.st.wait.limit");
                    continue;
                }
            }else{
                if(normal >= MAX_WRITES_PER_SCAN) continue;
                if(ClientVars.configs.size() >= QUEUE_LIMIT){
                    skipped = Core.bundle.get("client.sonka.procdriver.st.wait.queue");
                    continue;
                }
                if(net.client() && (tokens < 1f || ClientVars.ratelimitRemaining < ClientVars.ratelimitMax / 2)){
                    skipped = Core.bundle.get("client.sonka.procdriver.st.wait.limit");
                    continue;
                }
            }

            var req = new ConfigRequest(p, LogicBlock.compress(want, p.relativeConnections()));
            if(urgent){
                ClientVars.configs.addFirst(req);
                urgentN++;
            }else{
                ClientVars.configs.add(req);
                normal++;
            }
            tokens -= 1f;
            sentCode.put(key, want);
            sentAt.put(key, Time.time);
        }
        note = skipped;
        rr++;
    }

    /**
     * Срочно ли менять код: старый код держит огонь (`... 1 0`) по турели, а новый - уже нет.
     * Смена прицела между двумя целями срочной не считается: это обычное перенацеливание, а вот «стой, туда нельзя»
     * терпеть нельзя.
     */
    public static boolean urgent(String oldCode, String newCode){
        if(oldCode == null) return false;
        var was = fireLinks(oldCode);
        if(was.isEmpty()) return false;
        var now = fireLinks(newCode);
        for(var l : was){
            if(!now.contains(l)) return true;
        }
        return false;
    }

    /** Имена звеньев, по которым код сейчас ведёт огонь: строки `control shoot <звено> x y 1 0`. */
    private static ObjectSet<String> fireLinks(String code){
        var out = new ObjectSet<String>();
        for(String line : code.split("\n")){
            if(!line.startsWith("control shoot ") || !line.endsWith(" 1 0")) continue;
            String[] parts = line.split(" ");
            if(parts.length >= 7) out.add(parts[2]);
        }
        return out;
    }

    /** Относительные координаты в mlog: четверти тайла достаточно, лишние знаки только раздувают код и ломают сравнение «изменилось ли». */
    public static String tile(float world){
        int q = Math.round(Math.max(0f, world) / tilesize * 4f);
        int frac = q & 3;
        return (q >> 2) + (frac == 0 ? "" : frac == 2 ? ".5" : frac == 1 ? ".25" : ".75");
    }

    /** Строка `control shoot <link> x y <1|0> 0`; координаты в тайлах. */
    public static String shoot(String link, float wx, float wy, boolean fire){
        return "control shoot " + link + " " + tile(wx) + " " + tile(wy) + " " + (fire ? 1 : 0) + " 0\n";
    }

    /**
     * Снимок вражеской части мира на один скан: заряженные турели и РАБОТАЮЩИЕ ремонтные турели/пункты.
     * Списки копируются сразу - BlockIndexer.getEnemy отдаёт общий переиспользуемый массив.
     */
    public static final class Scan{
        /** Запас к радиусу лечения, в блоках: «рядом» - это не только строго внутри круга (юнит у края всё равно уйдёт под луч). */
        public static final float HEAL_MARGIN = 2f * tilesize;
        /** На сколько тиков вперёд смотрим положение юнита: пока выстрел дойдёт/код обновится, он успевает въехать в зону. */
        public static final float HEAL_PREDICT = 30f;
        /** Юнит, признанный лечимым, остаётся «неприкосновенным» ещё столько тиков: иначе у границы зоны цель дёргалась бы и жгла записи. */
        public static final float HEAL_HOLD = 60f;

        public final Seq<Building> chargedTurrets = new Seq<>();
        /** Видимые вражеские турели, которые НЕ заряжены (нет патронов/энергии, выключены): роль их не бьёт, но в окне объясняет почему. */
        public final Seq<Building> emptyTurrets = new Seq<>();
        /** Вражеские турели в тумане войны: их состояние клиенту неизвестно, роли они не цель. */
        public final Seq<Building> foggedTurrets = new Seq<>();
        /** Только РАБОТАЮЩИЕ ремонтные постройки (см. {@link #working}). */
        public final Seq<Building> repairs = new Seq<>();
        /** Сколько ремонтных построек НЕ работает (нет питания/выключены): в зону лечения они не входят. */
        public int repairsOff;
        /** ВСЕ вражеские ремонтные турели и пункты, включая неработающие: Знамение не целится в них и не стреляет сквозь них. */
        public final Seq<Building> repairsAll = new Seq<>();
        public Team team;
        private final IntFloatMap healedUntil = new IntFloatMap();

        public void reset(){
            healedUntil.clear();
        }

        public void refresh(Team t){
            team = t;
            chargedTurrets.clear();
            emptyTurrets.clear();
            foggedTurrets.clear();
            repairs.clear();
            repairsAll.clear();
            repairsOff = 0;
            var turrets = indexer.getEnemy(t, BlockFlag.turret);
            for(int i = 0; i < turrets.size; i++){
                var b = turrets.get(i);
                if(b.inFogTo(t)) foggedTurrets.add(b);
                else if(charged(b)) chargedTurrets.add(b);
                else emptyTurrets.add(b);
            }
            //ремонт считаем и «в тумане»: потерять защиту юнита из-за тумана хуже, чем лишний раз не выстрелить
            var rep = indexer.getEnemy(t, BlockFlag.repair);
            for(int i = 0; i < rep.size; i++){
                var b = rep.get(i);
                if(!(b.block instanceof RepairTurret)) continue;
                repairsAll.add(b);
                if(working(b)) repairs.add(b);
                else repairsOff++;
            }
            if(healedUntil.size > 512) healedUntil.clear();
        }

        /**
         * Ремонтная постройка действительно лечит: цела, не отключена логикой и запитана.
         * Питание смотрим по {@code power.status}, а не по {@code efficiency}: у RepairTurret энергия условная
         * (consumePowerCond: тратится только при цели), так что в простое efficiency = 0, а status показывает
         * реальную обеспеченность сети. Порог 0,25 - как у {@link #charged}: при меньшем лечение символическое.
         * Блок без расхода энергии (usage = 0, например патч карты) считается работающим всегда.
         */
        public static boolean working(Building b){
            if(!b.isValid() || !b.enabled) return false;
            var c = b.block.consPower;
            if(c == null || c.buffered || c.usage <= 0f || b.power == null) return true;
            return b.power.status > 0.25f;
        }

        /**
         * Юнит под защитой вражеского ремонта: сейчас или в ближайшие {@link #HEAL_PREDICT} тиков он окажется
         * в зоне лечения работающей ремонтной постройки (радиус - как в самой RepairTurret: по краю хитбокса, плюс
         * запас {@link #HEAL_MARGIN}). Признанный лечимым юнит {@link #HEAL_HOLD} тиков остаётся таким же.
         */
        public boolean healed(Unit u){
            if(repairs.isEmpty()) return false;
            boolean in = inZone(u.x, u.y, u.hitSize)
                || inZone(u.x + u.vel.x * HEAL_PREDICT, u.y + u.vel.y * HEAL_PREDICT, u.hitSize);
            if(in){
                healedUntil.put(u.id, Time.time + HEAL_HOLD);
                return true;
            }
            return Time.time < healedUntil.get(u.id, 0f);
        }

        private boolean inZone(float x, float y, float hitSize){
            for(int i = 0; i < repairs.size; i++){
                var b = repairs.get(i);
                float r = ((RepairTurret)b.block).repairRadius + hitSize / 2f + HEAL_MARGIN;
                if(Mathf.within(x, y, b.x, b.y, r)) return true;
            }
            return false;
        }
    }

    /**
     * Своя турель готова стрелять: патроны есть и энергия не нулевая (hasAmmo() уже включает canConsume()).
     * Порог 0.25 из {@link #charged} тут не нужен: частичное питание лишь замедляет перезарядку, а
     * молчать из-за него - значит, что Знамение на слабой сети не выстрелит НИКОГДА (в ванили оно бы стреляло медленно).
     */
    public static boolean ready(Building b){
        return b instanceof TurretBuild t && t.isValid() && t.enabled && t.hasAmmo();
    }

    /**
     * «Заряжена» = может выстрелить прямо сейчас. Item-турели - есть патроны (hasAmmo считает ammoPerShot);
     * энерготурели hasAmmo()==true всегда («вращаться можно, стрелять без энергии нельзя»), поэтому смотрим
     * на заряд энергосети. Статус энергии синхронизируется вместе со зданием (power.write в write()).
     */
    public static boolean charged(Building b){
        if(!(b instanceof TurretBuild t) || !t.isValid() || !t.enabled) return false;
        if(!t.hasAmmo() && !hasStoredAmmo(t)) return false;
        return t.block.consPower == null || t.power == null || t.power.status > 0.25f;
    }

    /**
     * Патроны лежат в самой турели (список ammo, синхронизируется сервером), независимо от расчёта потребления.
     * {@code hasAmmo()} у ЧУЖОЙ турели зависит от {@code potentialEfficiency}, который пересчитывает тик здания на
     * клиенте; пока он не отработал (свежий снимок, пауза, смена мира) заряженная турель выглядит пустой, и Рябь
     * «не видит целей». Ложное «заряжена» дёшево (снаряды упадут на турель, а турели и так цель), ложное «пуста» - роль мертва.
     */
    private static boolean hasStoredAmmo(TurretBuild t){
        if(!(t.block instanceof Turret turret)) return false;
        for(int i = 0; i < t.ammo.size; i++){
            if(t.ammo.get(i).amount >= turret.ammoPerShot) return true;
        }
        return false;
    }

    /**
     * Почему вражеская турель не считается заряженной (для окна роли; строка уже локализована). Отдельно различаем
     * «патронов нет совсем» и «патроны есть, но на выстрел не хватает».
     */
    public static String whyNot(Building b){
        if(!(b instanceof TurretBuild t)) return Core.bundle.get("client.sonka.procdriver.why.other");
        if(!t.isValid()) return Core.bundle.get("client.sonka.procdriver.why.dead");
        if(!t.enabled) return Core.bundle.get("client.sonka.procdriver.why.disabled");
        if(!t.hasAmmo()){
            int total = t instanceof mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild it ? it.totalAmmo : 0;
            return total > 0
                ? Core.bundle.format("client.sonka.procdriver.why.unsure", total)
                : Core.bundle.get("client.sonka.procdriver.why.noammo");
        }
        return Core.bundle.format("client.sonka.procdriver.why.nopower", Math.round(t.power == null ? 0f : t.power.status * 100f));
    }
}

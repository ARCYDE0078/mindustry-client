package sonkaextras.procdriver;

import arc.*;
import arc.struct.*;
import arc.util.*;
import mindustry.client.*;
import mindustry.client.utils.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.*;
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
 * - пишем только при изменении (роли детерминированы);
 * - не больше {@link #MAX_WRITES_PER_SCAN} записей за скан и не лезем в очередь, если там уже висит
 *   {@link #QUEUE_LIMIT}+ запросов или осталась половина лимита (оставляем запас игроку и
 *   AutoTransfer/Ripple-подобным фичам).
 */
public final class ProcDriver{
    public static final String enabledKey = "sonka-procdriver";
    /** Префикс маркера в первой строке кода. */
    public static final String marker = "# sonka:";

    /** Интервал скана. 20 тиков = 3 раза в секунду: выстрел знамения рельсовый, мгновенный, чаще не нужно. */
    private static final float SCAN_TICKS = 20f;
    private static final int MAX_WRITES_PER_SCAN = 2;
    private static final int QUEUE_LIMIT = 4;
    /** Если записанный код так и не появился в процессоре (запись потерялась) - повторяем через столько тиков. */
    private static final float RETRY_TICKS = 240f;

    private static final Seq<ProcRole> roles = Seq.with(new RippleRole(), new ForeshadowRole());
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

    private ProcDriver(){}

    /** Вызывается из Main.kt (только слушатели, как у остальных sonkaextras). */
    public static void init(){
        Events.run(Trigger.update, ProcDriver::update);
        Events.on(WorldLoadEvent.class, e -> {
            sentCode.clear();
            sentAt.clear();
            statuses.clear();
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

    public static @Nullable ProcRole roleOf(String code){
        if(code == null || !code.startsWith(marker)) return null;
        int end = code.indexOf('\n');
        String id = code.substring(marker.length(), end < 0 ? code.length() : end).trim();
        return roles.find(r -> r.id().equals(id));
    }

    /** Назначить процессору роль (кнопка в окне процессора): пишется заглушка с маркером, остальное допишет драйвер. */
    public static void assign(LogicBuild proc, ProcRole role){
        ClientVars.configs.add(new ConfigRequest(proc, LogicBlock.compress(marker + role.id() + "\nend\n", proc.relativeConnections())));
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

    private static void update(){
        if(state.isMenu() || state.isPaused() || player == null || !enabled()) return;
        if((timer += Time.delta) < SCAN_TICKS) return;
        timer = 0f;

        //бюджет: в очереди уже что-то копится или на сервере осталось меньше половины лимита - пропускаем скан
        if(ClientVars.configs.size() >= QUEUE_LIMIT){
            note = Core.bundle.get("client.sonka.procdriver.st.wait.queue");
            return;
        }
        if(net.client() && ClientVars.ratelimitRemaining < ClientVars.ratelimitMax / 2){
            note = Core.bundle.get("client.sonka.procdriver.st.wait.limit");
            return;
        }
        note = "";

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
        if(managed == null) return;

        scan.refresh(team);
        int writes = 0;
        for(int n = 0; n < managed.size && writes < MAX_WRITES_PER_SCAN; n++){
            var p = managed.get((rr + n) % managed.size);
            var role = roleOf(p.code);
            if(role == null) continue;

            String want = role.generate(p, p.links, scan);
            int key = p.pos();
            if(want == null || want.equals(p.code)){
                sentCode.remove(key);
                continue;
            }
            //уже отправляли именно это и ждём, пока сервер вернёт - не дублируем
            if(want.equals(sentCode.get(key)) && Time.time - sentAt.get(key, -1e9f) < RETRY_TICKS) continue;

            ClientVars.configs.add(new ConfigRequest(p, LogicBlock.compress(want, p.relativeConnections())));
            sentCode.put(key, want);
            sentAt.put(key, Time.time);
            writes++;
        }
        rr++;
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
     * Снимок вражеской части мира на один скан: заряженные турели и ремонтные турели.
     * Списки копируются сразу - BlockIndexer.getEnemy отдаёт общий переиспользуемый массив.
     */
    public static final class Scan{
        public final Seq<Building> chargedTurrets = new Seq<>();
        public final Seq<Building> repairs = new Seq<>();
        public Team team;

        public void refresh(Team t){
            team = t;
            chargedTurrets.clear();
            repairs.clear();
            var turrets = indexer.getEnemy(t, BlockFlag.turret);
            for(int i = 0; i < turrets.size; i++){
                var b = turrets.get(i);
                if(charged(b) && !b.inFogTo(t)) chargedTurrets.add(b);
            }
            var rep = indexer.getEnemy(t, BlockFlag.repair);
            for(int i = 0; i < rep.size; i++){
                var b = rep.get(i);
                if(b.block instanceof RepairTurret && !b.inFogTo(t)) repairs.add(b);
            }
        }

        /** Юнит в зоне лечения хотя бы одной вражеской ремонтной турели (радиус - как в самой RepairTurret: по краю хитбокса). */
        public boolean healed(Unit u){
            for(int i = 0; i < repairs.size; i++){
                var b = repairs.get(i);
                if(u.within(b, ((RepairTurret)b.block).repairRadius + u.hitSize / 2f)) return true;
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
        return b instanceof TurretBuild t && t.isValid() && t.hasAmmo();
    }

    /**
     * «Заряжена» = может выстрелить прямо сейчас. Item-турели - есть патроны (hasAmmo считает ammoPerShot);
     * энерготурели hasAmmo()==true всегда («вращаться можно, стрелять без энергии нельзя»), поэтому смотрим
     * на заряд энергосети. Статус энергии синхронизируется вместе со зданием (power.write в write()).
     */
    public static boolean charged(Building b){
        if(!(b instanceof TurretBuild t) || !t.isValid()) return false;
        if(!t.hasAmmo()) return false;
        return t.block.consPower == null || t.power == null || t.power.status > 0.25f;
    }
}

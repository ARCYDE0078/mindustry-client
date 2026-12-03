package sonkaextras;

import arc.Core;
import arc.math.Mathf;
import arc.scene.ui.layout.Table;
import arc.struct.IntMap;
import arc.struct.Seq;
import arc.util.Strings;
import mindustry.ctype.UnlockableContent;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.type.UnitType;
import mindustry.world.blocks.storage.CoreBlock;

import static mindustry.Vars.*;

/**
 * База данных: что бывает при ГИБЕЛИ юнита. Две вещи, которых ванильная база не показывает:
 * <ol>
 *   <li><b>Урон от падения</b> - страница юнита. Падает только летающий юнит с {@code createWreck}
 *       ({@code UnitComp.destroy}): базовый урон {@code hitSize^0.75 * crashDamageMultiplier * 2.5} в радиусе
 *       {@code hitSize^0.94 * 1.25}, только по НАЗЕМНЫМ целям. Наземные юниты получают его со спадом по расстоянию
 *       (от 100% в центре до 40% на краю, {@code Damage.calculateDamage}), а здания - БЕЗ спада и КАЖДОЙ своей клеткой
 *       в круге: {@code Damage.completeDamage} зовёт {@code build.damage} на каждую клетку, поэтому здание N x N
 *       получает до N^2 ударов (Oct: 58 на клетку, 5x5 = ~1450).</li>
 *   <li><b>Груз юнита</b> - страница предмета. Юнит с грузом при гибели взрывается ({@code Damage.dynamicExplosion}):
 *       взрывоопасность даёт волны урона, заряд - молнии, воспламеняемость выше 100% - огненные шары.
 *       Эффект зависит от количества: показываем по вместимости юнитов (группируем юниты с одинаковой).</li>
 * </ol>
 * Формулы ПОВТОРЕНЫ из {@code UnitComp.destroy}/{@code Damage.dynamicExplosion} (в движок не лезем - правка
 * чужого кода ради вывода в UI не стоит риска расхождения при слиянии upstream). Если там что-то поменяют -
 * поменять здесь; {@code DbDeathInfoTest} держит числа на примерах.
 * <p>
 * Секция дорисовывается в конец статов {@code ContentInfoDialog.show} каждый раз при открытии страницы,
 * поэтому тумблер {@link #key} действует вживую, без перезапуска. Работает и в кампании, и из меню.
 */
public final class DbDeathInfo{
    public static final String key = "sonka-dbdeathinfo";

    private DbDeathInfo(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, true);
    }

    //-------------------------------------------------------------------------------- формулы

    /** Падает ли юнит при гибели и бьёт ли по земле ({@code UnitComp.destroy}: flying && createWreck). */
    public static boolean crashes(UnitType type){
        return type.flying && type.createWreck;
    }

    /** Урон падения при множителе правил 1 (в игре умножается на {@code rules.unitCrashDamage(team)}). */
    public static float crashDamage(float hitSize, float crashDamageMultiplier){
        return Mathf.pow(hitSize, 0.75f) * crashDamageMultiplier * 2.5f;
    }

    /** Радиус падения в мировых единицах (клетка = 8). */
    public static float crashRadius(float hitSize){
        return Mathf.pow(hitSize, 0.94f) * 1.25f;
    }

    /** Радиус круга клеток, по которым бьёт {@code Damage.completeDamage}: {@code (int)(radius / tilesize)}. */
    public static int crashTiles(float hitSize){
        return (int)(crashRadius(hitSize) / tilesize);
    }

    /** Сколько клеток всего в круге радиуса {@code trad} ({@code dx*dx + dy*dy <= trad*trad}). */
    public static int circleTiles(int trad){
        int n = 0;
        for(int dx = -trad; dx <= trad; dx++){
            for(int dy = -trad; dy <= trad; dy++){
                if(dx * dx + dy * dy <= trad * trad) n++;
            }
        }
        return n;
    }

    /**
     * Максимум клеток здания {@code size x size}, попадающих в круг радиуса {@code trad}, если падение пришлось на
     * лучшую для этого точку: столько раз здание получит {@link #crashDamage} (клетки считаются по отдельности).
     */
    public static int tilesHit(int size, int trad){
        int best = 0;
        for(int ox = -trad - size; ox <= trad; ox++){
            for(int oy = -trad - size; oy <= trad; oy++){
                int n = 0;
                for(int i = 0; i < size; i++){
                    for(int j = 0; j < size; j++){
                        int dx = ox + i, dy = oy + j;
                        if(dx * dx + dy * dy <= trad * trad) n++;
                    }
                }
                best = Math.max(best, n);
            }
        }
        return best;
    }

    /** Доля урона падения по наземному юниту на краю радиуса ({@code Damage.calculateDamage}: lerp(1 - d/r, 1, 0.4)). */
    public static final float EDGE_FALLOFF = 0.4f;

    /** Базовый радиус взрыва юнита в мировых единицах: {@code (bounds() + legLength/1.7) / 2}, bounds = hitSize * 2. */
    public static float deathRadius(float hitSize, float legLength){
        return (hitSize * 2f + legLength / 1.7f) / 2f;
    }

    /** Результат взрыва груза: что реально произойдёт при гибели юнита с {@code amount} предмета. */
    public static final class Cargo{
        public int amount;
        /** Итоговые величины движка (с базой 2 у взрывоопасности). */
        public float explosiveness, flammability, power;
        /** Волны урона и урон одной волны (в центре; к краю спадает). */
        public int waves;
        public float perWave;
        /** Молнии: число и урон каждой. */
        public int lightning;
        public float lightningDamage;
        /** Огненные шары (только если у предмета воспламеняемость выше 1). */
        public int fireballs;

        public boolean any(){
            return waves > 0 || lightning > 0 || fireballs > 0;
        }
    }

    /** Те же числа, что считает {@code UnitComp.destroy} + {@code Damage.dynamicExplosion} для груза из {@code amount} штук. */
    public static Cargo cargo(float itemExplosiveness, float itemFlammability, float itemCharge, int amount){
        Cargo c = new Cargo();
        c.amount = amount;
        c.explosiveness = 2f + itemExplosiveness * amount * 1.53f;
        c.flammability = itemFlammability * amount / 1.9f;
        c.power = itemCharge * Mathf.pow(amount, 1.11f) * 160f;

        c.waves = c.explosiveness <= 2f ? 0 : Mathf.clamp((int)(c.explosiveness / 11f), 1, 25);
        c.perWave = c.explosiveness / 2f;

        //движок крутит цикл «i < clamp(x)» по float, поэтому дробная часть даёт ещё одну штуку
        c.lightning = (int)Math.ceil(Mathf.clamp(c.power / 700f, 0f, 8f));
        c.lightningDamage = 3f + Mathf.pow(c.power, 0.35f);

        c.fireballs = itemFlammability > 1f ? (int)Math.ceil(Mathf.clamp(c.flammability / 4f, 0f, 30f)) : 0;
        return c;
    }

    /** Радиус последней (самой большой) волны взрыва в мировых единицах. */
    public static float lastWaveRadius(Cargo c, float deathRadius){
        return Mathf.clamp(deathRadius + c.explosiveness, 0f, 50f);
    }

    //-------------------------------------------------------------------------------- UI

    /** Вызывается из {@code ContentInfoDialog.show} после блока статов; для остального контента ничего не делает. */
    public static void addTo(UnlockableContent content, Table table){
        if(!enabled()) return;
        if(content instanceof UnitType unit){
            unitSection(unit, table);
        }else if(content instanceof Item item){
            itemSection(item, table);
        }
    }

    private static String fix(float v){
        return Strings.autoFixed(v, 1);
    }

    private static void header(Table table){
        table.add("@client.sonka.dbdeath.title").color(Pal.accent).fillX().padTop(10).row();
    }

    private static void unitSection(UnitType unit, Table table){
        header(table);

        if(!unit.flying || !unit.createWreck){
            String value = Core.bundle.get(!unit.flying ? "client.sonka.dbdeath.crash.ground" : "client.sonka.dbdeath.crash.nowreck");
            table.table(inset -> {
                inset.left();
                inset.add("[lightgray]" + Core.bundle.get("client.sonka.dbdeath.crash") + ":[] ").left().top();
                inset.add(value).left();
            }).fillX().padLeft(10).row();
            return;
        }

        float dmg = crashDamage(unit.hitSize, unit.crashDamageMultiplier);
        float radius = crashRadius(unit.hitSize) / tilesize;
        int trad = crashTiles(unit.hitSize);

        //наземные юниты: спад от центра к краю; здания: ПО КЛЕТКАМ без спада (см. javadoc класса)
        line(table, "client.sonka.dbdeath.crash.units", fix(dmg), fix(dmg * EDGE_FALLOFF), fix(radius));

        StringBuilder sizes = new StringBuilder();
        int total = circleTiles(trad);
        for(int size = 1; size <= 5; size++){
            int hit = tilesHit(size, trad);
            if(sizes.length() > 0) sizes.append(",  ");
            sizes.append(size).append('x').append(size).append(": [white]").append(Math.round(dmg * hit)).append("[]");
            if(hit >= total) break; //дальше круг уже целиком покрыт - цифра не растёт
        }
        line(table, "client.sonka.dbdeath.crash.blocks", fix(dmg), trad);
        line(table, "client.sonka.dbdeath.crash.sizes", sizes.toString());

        table.add("[gray]" + Core.bundle.get("client.sonka.dbdeath.crash.note")).left().padLeft(10).padTop(4)
            .width(460f).wrap().fillX().row();
    }

    private static void line(Table table, String bundleKey, Object... args){
        table.add(Core.bundle.format(bundleKey, args)).left().padLeft(10).row();
    }

    private static void itemSection(Item item, Table table){
        header(table);

        //юниты, чей груз реально взрывается: те, что спавнит ядро (alpha/beta/gamma и т.п.), при гибели не взрываются
        //(spawnedByCore) - их вместимость в расчёт не берём; группируем по вместимости
        Seq<UnitType> core = new Seq<>();
        for(var b : content.blocks()){
            if(b instanceof CoreBlock cb && cb.unitType != null) core.addUnique(cb.unitType);
        }
        IntMap<Seq<UnitType>> groups = new IntMap<>();
        for(UnitType u : content.units()){
            if(u.isHidden() || u.hideDatabase || u.internal || u.itemCapacity <= 0 || core.contains(u)) continue;
            groups.get(u.itemCapacity, Seq::new).add(u);
        }

        Seq<Integer> caps = new Seq<>();
        for(var e : groups) caps.add(e.key);
        caps.sort();

        boolean shown = false;
        for(int cap : caps){
            Cargo c = cargo(item.explosiveness, item.flammability, item.charge, cap);
            if(!c.any()) continue;
            shown = true;

            Seq<UnitType> units = groups.get(cap);
            float radius = 0f;
            for(UnitType u : units) radius = Math.max(radius, deathRadius(u.hitSize, u.legLength));

            StringBuilder sb = new StringBuilder();
            if(c.waves > 0){
                sb.append(Core.bundle.format("client.sonka.dbdeath.cargo.blast", c.waves, fix(c.perWave), fix(lastWaveRadius(c, radius) / tilesize), fix(c.waves * c.perWave)));
            }
            if(c.lightning > 0){
                if(sb.length() > 0) sb.append("\n");
                sb.append(Core.bundle.format("client.sonka.dbdeath.cargo.lightning", c.lightning, fix(c.lightningDamage)));
            }
            if(c.fireballs > 0){
                if(sb.length() > 0) sb.append("\n");
                sb.append(Core.bundle.format("client.sonka.dbdeath.cargo.fire", c.fireballs));
            }
            String text = sb.toString();

            table.table(row -> {
                row.left().top();
                row.add("[accent]" + cap + "[] " + Core.bundle.get("client.sonka.dbdeath.cargo.pcs")).left().top().padRight(8f);
                row.table(info -> {
                    info.left();
                    info.add(text).left().row();
                    info.table(icons -> {
                        icons.left();
                        int n = 0;
                        for(UnitType u : units){
                            icons.image(u.uiIcon).size(24f).padRight(2f).tooltip(u.localizedName);
                            if(++n % 12 == 0) icons.row();
                        }
                    }).left().padTop(2f);
                });
            }).fillX().padLeft(10).padTop(4f).row();
        }

        if(!shown){
            table.add("[lightgray]" + Core.bundle.get("client.sonka.dbdeath.cargo.none")).left().padLeft(10).row();
        }
        table.add("[gray]" + Core.bundle.get("client.sonka.dbdeath.cargo.note")).left().padLeft(10).padTop(4f).wrap().width(460f).row();
    }
}

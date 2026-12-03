package sonkaextras;

import arc.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Падение юнита на НАСТОЯЩЕМ движке (headless): реально убиваем Oct над зданиями разных размеров и над наземными
 * юнитами и сверяем потери с цифрами {@link DbDeathInfo}. Нужно потому, что формула одной клетки здесь недостаточна:
 * {@code Damage.completeDamage} бьёт здание КАЖДОЙ его клеткой в круге (баг-репорт: Oct нанёс ~1,5к, а в базе было 58).
 */
public class DbDeathCrashTest{
    static final int CX = 60, CY = 60;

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
        state.rules.unitCapVariable = false;
        state.rules.unitCap = 1000; //без ядра лимит юнитов = 0, и add() сразу убивает юнита
        Tiles tiles = world.resize(120, 120);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
    }

    /** Убить Oct команды sharded в центре клетки (CX, CY). */
    void crashOct(){
        Unit oct = UnitTypes.oct.create(Team.sharded);
        oct.set(CX * tilesize, CY * tilesize);
        oct.add();
        oct.destroy();
        Time.update(); //tileDamage/Time.run(0) тоже отрабатывает на следующем тике
        Time.update();
    }

    /** Здание size x size вокруг клетки (CX, CY) команды crux; возвращает потерю здоровья после падения Oct. */
    float lossOf(Block block){
        setup();
        world.tile(CX, CY).setBlock(block, Team.crux, 0);
        Building b = world.tile(CX, CY).build;
        assertNotNull(b, block.name);
        float before = b.health;
        crashOct();
        return before - b.health;
    }

    @Test
    void octDamageMatchesPerTileFormula(){
        float hit = UnitTypes.oct.hitSize;
        float dmg = DbDeathInfo.crashDamage(hit, UnitTypes.oct.crashDamageMultiplier);
        int trad = DbDeathInfo.crashTiles(hit);
        assertEquals(57.8f, dmg, 0.1f);
        assertEquals(8, trad); //радиус падения Oct = 66^0.94 * 1.25 = 64.2 = 8 клеток

        Block[] blocks = {Blocks.copperWall, Blocks.copperWallLarge, Blocks.ripple, Blocks.spectre, Blocks.coreNucleus};
        for(Block block : blocks){
            //куда бы ни пришёлся центр здания, при центре падения в его клетке все клетки лежат в круге radius 8
            int expectedTiles = block.size * block.size;
            float expected = expectedTiles * Damage.applyArmor(dmg, block.armor);
            float loss = lossOf(block);
            Log.info("[CRASH] @ size=@ armor=@ loss=@ expected=@ (tiles=@)", block.name, block.size, block.armor, loss, expected, expectedTiles);
            assertEquals(expected, loss, expected * 0.02f + 0.5f, block.name + ": потеря здоровья должна быть клетки * урон");
            assertTrue(DbDeathInfo.tilesHit(block.size, trad) >= expectedTiles, "tilesHit не меньше фактического попадания для " + block.name);
        }
    }

    @Test
    void nucleusTakesAboutFifteenHundred(){
        //то, что видел sonka в игре: «Oct нанёс 1,5к, а в базе 58»
        float loss = lossOf(Blocks.coreNucleus);
        assertTrue(loss > 1400f && loss < 1500f, "nucleus 5x5: " + loss);
    }

    @Test
    void groundUnitsGetFalloff(){
        float dmg = DbDeathInfo.crashDamage(UnitTypes.oct.hitSize, 1f);
        float radius = DbDeathInfo.crashRadius(UnitTypes.oct.hitSize);

        float[] fractions = {0f, 0.5f, 0.9f};
        Unit[] daggers = new Unit[fractions.length];
        for(int i = 0; i < daggers.length; i++){
            Unit d = UnitTypes.dagger.create(Team.crux);
            //по диагонали-невозможно разнести, разносим по оси X и по Y, чтобы не перекрывались; здоровье даггера 130 > 58
            d.set(CX * tilesize + radius * fractions[i], CY * tilesize + (i == 0 ? 0 : i * 0.01f));
            d.add();
            daggers[i] = d;
        }
        state.teams.updateTeamStats(); //квадродерево юнитов команд (в игре обновляет Logic)
        float[] before = new float[daggers.length];
        for(int i = 0; i < daggers.length; i++) before[i] = daggers[i].health;

        Unit oct = UnitTypes.oct.create(Team.sharded);
        oct.set(CX * tilesize, CY * tilesize);
        oct.add();
        oct.destroy();

        for(int i = 0; i < daggers.length; i++){
            float expected = dmg * (DbDeathInfo.EDGE_FALLOFF + (1f - DbDeathInfo.EDGE_FALLOFF) * (1f - fractions[i]));
            float loss = before[i] - daggers[i].health;
            Log.info("[CRASH] dagger at @ r: loss=@ expected=@", fractions[i], loss, expected);
            assertEquals(expected, loss, 0.6f, "даггер на " + fractions[i] + " радиуса");
        }
    }


    /** Урон дагеру (здоровье 10000, броня 0) в центре от гибели Zenith с грузом: разница с контролем без груза. */
    float lossFromZenith(Item item, int amount){
        setup();
        state.rules.damageExplosions = true;
        Unit target = UnitTypes.dagger.create(Team.crux);
        target.health = 10000f;
        target.set(CX * tilesize, CY * tilesize);
        target.add();
        Unit z = UnitTypes.zenith.create(Team.sharded);
        z.set(CX * tilesize, CY * tilesize);
        z.add();
        if(item != null) z.addItem(item, amount);
        state.teams.updateTeamStats();
        float before = target.health;
        z.destroy();
        for(int i = 0; i < 80; i++) Time.update(); //волны взрыва идут по Time.run(i * 2)
        return before - target.health;
    }

    @Test
    void blastCargoMatchesWavesTimesDamage(){
        float control = lossFromZenith(null, 0); //только падение самого Zenith
        for(int amount : new int[]{10, 30, 80}){
            var c = DbDeathInfo.cargo(Items.blastCompound.explosiveness, Items.blastCompound.flammability, Items.blastCompound.charge, amount);
            float loss = lossFromZenith(Items.blastCompound, amount) - control;
            float expected = c.waves * c.perWave;
            Log.info("[CARGO] blast x@: waves=@ perWave=@ expected=@ loss=@", amount, c.waves, c.perWave, expected, loss);
            assertEquals(expected, loss, expected * 0.02f + 0.5f, "blast x" + amount);
        }
    }

    @Test
    void airUnitsAreNotHit(){
        Unit flare = UnitTypes.flare.create(Team.crux);
        flare.set(CX * tilesize, CY * tilesize);
        flare.add();
        state.teams.updateTeamStats();
        float before = flare.health;
        crashOct();
        assertEquals(before, flare.health, 0.001f, "воздушных падение не бьёт");
    }
}

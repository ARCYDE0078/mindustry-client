package sonkaextras.fd;

import arc.*;
import arc.struct.*;
import arc.util.*;
import mindustry.client.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Фильтры режима команд на НАСТОЯЩЕМ движке (headless): какие юниты подходят под каждый фильтр, порог раненых,
 * спрятанные клиентом юниты и выбор фабрик. Кнопки и тосты здесь не проверяются - только логика, из которой они собраны.
 */
public class RtsGroupsTest{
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
        state.rules.unitCap = 1000;
        Tiles tiles = world.resize(60, 60);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        Core.settings.remove(RtsGroups.woundKey);
        ClientVars.hidingUnits = false;
        ClientVars.hidingAirUnits = false;
    }

    @AfterEach
    void cleanup(){
        Core.settings.remove(RtsGroups.woundKey);
        ClientVars.hidingUnits = false;
        ClientVars.hidingAirUnits = false;
    }

    /** Юнит с командным контроллером, чтобы {@code isCommandable()} не зависел от правил команды. */
    Unit spawn(UnitType type, Team team){
        Unit u = type.create(team);
        u.controller(new mindustry.ai.types.CommandAI());
        u.set(10 * tilesize, 10 * tilesize);
        u.add();
        return u;
    }

    Seq<Unit> pick(RtsGroups.Kind kind){
        //team.data().units движок пересобирает раз в тик (Logic.update) - в тесте тиков нет, делаем то же вручную
        state.teams.updateTeamStats();
        return RtsGroups.pick(Team.sharded, kind, new Seq<>());
    }

    @Test
    void typeFiltersSplitUnitsByRole(){
        Unit dagger = spawn(UnitTypes.dagger, Team.sharded); //земля, атака
        Unit flare = spawn(UnitTypes.flare, Team.sharded);   //воздух, атака
        Unit poly = spawn(UnitTypes.poly, Team.sharded);     //воздух, помощь (строит и лечит)
        Unit risso = spawn(UnitTypes.risso, Team.sharded);   //море, атака

        assertEquals(Seq.with(flare, poly), pick(RtsGroups.Kind.flying).sort(u -> u.id));
        assertEquals(Seq.with(risso), pick(RtsGroups.Kind.naval));
        assertEquals(Seq.with(dagger), pick(RtsGroups.Kind.ground), "земля - не летает и не плавает");

        Seq<Unit> offense = pick(RtsGroups.Kind.offense);
        assertTrue(offense.contains(dagger) && offense.contains(flare) && offense.contains(risso));
        assertFalse(offense.contains(poly), "поли помогает, а не атакует");
        assertTrue(pick(RtsGroups.Kind.support).contains(poly));
        assertFalse(pick(RtsGroups.Kind.support).contains(dagger));
    }

    @Test
    void enemiesAndNonCommandableAreNeverPicked(){
        spawn(UnitTypes.dagger, Team.crux);
        Unit plain = UnitTypes.dagger.create(Team.sharded);
        plain.controller(new mindustry.ai.types.GroundAI()); //не под командой игрока
        plain.add();

        assertEquals(0, pick(RtsGroups.Kind.ground).size);
    }

    @Test
    void woundThresholdSplitsHighAndLow(){
        Unit healthy = spawn(UnitTypes.dagger, Team.sharded);
        Unit hurt = spawn(UnitTypes.dagger, Team.sharded);
        hurt.health = hurt.maxHealth * 0.3f;

        assertEquals(Seq.with(healthy), pick(RtsGroups.Kind.high));
        assertEquals(Seq.with(hurt), pick(RtsGroups.Kind.low));

        //порог 20%: 30% здоровья уже «целый»
        Core.settings.put(RtsGroups.woundKey, 20);
        assertTrue(pick(RtsGroups.Kind.high).contains(hurt));
        assertEquals(0, pick(RtsGroups.Kind.low).size);

        //битый порог 0 не должен делать всех «целыми»: подставляется 50%
        Core.settings.put(RtsGroups.woundKey, 0);
        assertEquals(Seq.with(hurt), pick(RtsGroups.Kind.low));
    }

    @Test
    void hiddenUnitsAreSkippedByNewSelection(){
        Unit dagger = spawn(UnitTypes.dagger, Team.sharded);
        Unit flare = spawn(UnitTypes.flare, Team.sharded);

        ClientVars.hidingAirUnits = true;
        assertEquals(Seq.with(dagger), pick(RtsGroups.Kind.high), "воздушных спрятали - рамка их не берёт");

        ClientVars.hidingUnits = true;
        assertEquals(0, pick(RtsGroups.Kind.high).size, "спрятали всех");

        ClientVars.hidingUnits = false;
        ClientVars.hidingAirUnits = false;
        assertTrue(pick(RtsGroups.Kind.high).contains(flare));
    }

    @Test
    void factoriesAreOnlyOwnProduction(){
        world.tile(10, 10).setBlock(Blocks.groundFactory, Team.sharded, 0);
        world.tile(20, 10).setBlock(Blocks.additiveReconstructor, Team.sharded, 0);
        world.tile(30, 10).setBlock(Blocks.groundFactory, Team.crux, 0); //чужая
        world.tile(40, 10).setBlock(Blocks.conveyor, Team.sharded, 0);   //не фабрика

        Seq<Building> found = RtsGroups.factories(Team.sharded, new Seq<>());

        assertEquals(2, found.size);
        assertTrue(found.allMatch(b -> b.team == Team.sharded && RtsGroups.production(b)));
        assertFalse(RtsGroups.production(world.tile(40, 10).build));
    }
}

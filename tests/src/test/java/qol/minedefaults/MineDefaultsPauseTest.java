package qol.minedefaults;

import arc.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import qol.core.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/** Что дефолты добычи отдают назад при общем выключателе юнит-автоматики. */
public class MineDefaultsPauseTest{
    Player oldPlayer, teammate;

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
        Tiles tiles = world.resize(40, 40);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
        reset();

        oldPlayer = player;
        player = Player.create();
        player.team(Team.sharded);
        player.unit(UnitTypes.alpha.create(Team.sharded));
        teammate = Player.create();
        teammate.team(Team.sharded);
        teammate.name("friend");
    }

    @AfterEach
    void cleanup(){
        player = oldPlayer;
        reset();
    }

    static void reset(){
        Core.settings.remove(UnitAutomation.pausedKey);
        Core.settings.remove(UnitAutomation.priorityKey);
        UnitAutomation.clear();
        ManualControl.clear();
        UnitClaims.clear();
    }

    Unit spawn(UnitType type, UnitCommand command){
        Unit u = type.create(Team.sharded);
        u.spawnedByCore = true; // без ядра лимит юнитов 0: add() иначе тут же убил бы юнита
        u.set(100f, 100f);
        u.add();
        Call.setUnitCommand(player, new int[]{u.id}, command);
        return u;
    }

    static UnitCommand command(Unit u){
        return ((CommandAI)u.controller()).currentCommand();
    }

    /** «Давно»: окно ожидания приказа по сети уже прошло. */
    static long longAgo(){
        return Time.millis() - 60_000L;
    }

    @Test
    void fleeingAndDivertedGoBackToMining(){
        MineDefaultsFeature feature = new MineDefaultsFeature();
        Unit fled = spawn(UnitTypes.poly, UnitCommand.moveCommand);
        Unit diverted = spawn(UnitTypes.poly, UnitCommand.assistCommand);
        Unit abundant = spawn(UnitTypes.poly, UnitCommand.assistCommand);
        Unit changed = spawn(UnitTypes.poly, UnitCommand.rebuildCommand);
        Unit friends = spawn(UnitTypes.poly, UnitCommand.assistCommand);
        feature.fleeing.put(fled.id, longAgo());
        feature.diverted.put(diverted.id, longAgo());
        feature.abundanceDiverted.put(abundant.id, longAgo());
        feature.diverted.put(changed.id, longAgo());
        feature.diverted.put(friends.id, longAgo());
        Core.settings.put(UnitAutomation.priorityKey, true);
        UnitAutomation.commanded(teammate, friends);

        feature.standDown();

        assertSame(UnitCommand.mineCommand, command(fled));
        assertSame(UnitCommand.mineCommand, command(diverted));
        assertSame(UnitCommand.mineCommand, command(abundant));
        assertSame(UnitCommand.rebuildCommand, command(changed), "его увели не мы");
        assertSame(UnitCommand.assistCommand, command(friends), "юнит тиммейта не трогаем");
        assertTrue(feature.fleeing.isEmpty() && feature.diverted.isEmpty() && feature.abundanceDiverted.isEmpty());
    }
}

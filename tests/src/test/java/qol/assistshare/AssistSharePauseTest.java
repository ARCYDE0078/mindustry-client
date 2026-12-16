package qol.assistshare;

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

/** Что Assist Split отдаёт назад при общем выключателе юнит-автоматики. */
public class AssistSharePauseTest{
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

    AssistShareFeature feature;

    Unit parked(UnitCommand now){
        Unit u = spawn(UnitTypes.nova, now);
        feature.assignedPlayer.put(u.id, teammate.id);
        feature.parked.add(u.id);
        feature.lastCommandSent.put(u.id, longAgo());
        return u;
    }

    @Test
    void parkedUnitsGoBackToAssist(){
        feature = new AssistShareFeature();
        Unit a = parked(UnitCommand.moveCommand);
        Unit changed = parked(UnitCommand.rebuildCommand); // кто-то уже увёл на другую команду
        Unit friends = parked(UnitCommand.moveCommand);
        Core.settings.put(UnitAutomation.priorityKey, true);
        UnitAutomation.commanded(teammate, friends);

        feature.releaseAll();

        assertSame(UnitCommand.assistCommand, command(a));
        assertSame(UnitCommand.rebuildCommand, command(changed));
        assertSame(UnitCommand.moveCommand, command(friends), "юнит тиммейта не трогаем");
        assertTrue(feature.assignedPlayer.isEmpty());
    }
}

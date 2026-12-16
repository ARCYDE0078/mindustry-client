package qol.core;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Общий выключатель юнит-автоматики и приоритет приказам тиммейтов ({@link UnitAutomation}) на настоящем движке:
 * приказы тиммейта идут через настоящий {@code Call} (без сети он применяется сразу), значит проверяются и хуки
 * в InputHandler.
 */
public class UnitAutomationTest{
    static boolean inited;

    Player oldPlayer, teammate;

    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
        if(!inited){
            UnitAutomation.init();
            inited = true;
        }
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
        player = person("me");
        player.unit(UnitTypes.alpha.create(Team.sharded));
        teammate = person("friend");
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
    }

    static Player person(String name){
        Player p = Player.create();
        p.team(Team.sharded);
        p.name(name);
        return p;
    }

    static Unit spawn(UnitType type, Team team){
        Unit u = type.create(team);
        u.spawnedByCore = true; // без ядра лимит юнитов 0: add() иначе тут же убил бы юнита
        u.set(100f, 100f);
        u.add();
        return u;
    }

    static UnitCommand command(Unit u){
        return ((CommandAI)u.controller()).currentCommand();
    }

    static void priority(){
        Core.settings.put(UnitAutomation.priorityKey, true);
    }

    @Test
    void bothSettingsOffByDefault(){
        assertFalse(UnitAutomation.paused());
        assertFalse(UnitAutomation.priority());
    }

    @Test
    void everyKindOfTeammateOrderMarksTheUnit(){
        priority();
        Unit a = spawn(UnitTypes.nova, Team.sharded);
        Unit b = spawn(UnitTypes.nova, Team.sharded);
        Unit c = spawn(UnitTypes.nova, Team.sharded);
        Unit d = spawn(UnitTypes.nova, Team.sharded);

        Call.setUnitCommand(teammate, new int[]{a.id}, UnitCommand.moveCommand);
        Call.setUnitStance(teammate, new int[]{b.id}, UnitStance.holdFire, true);
        Call.commandUnits(teammate, new int[]{c.id}, null, null, new Vec2(200f, 200f), false, true);
        Call.unitControl(teammate, d);

        assertTrue(UnitAutomation.teammates(a.id), "команда");
        assertTrue(UnitAutomation.teammates(b.id), "стойка");
        assertTrue(UnitAutomation.teammates(c.id), "приказ в точку");
        assertTrue(UnitAutomation.teammates(d.id), "вселение");
    }

    @Test
    void ownAndForeignOrdersDoNotMark(){
        priority();
        Unit mine = spawn(UnitTypes.nova, Team.sharded);
        Unit enemy = spawn(UnitTypes.nova, Team.crux);

        Call.setUnitCommand(player, new int[]{mine.id}, UnitCommand.moveCommand);
        UnitAutomation.commanded(teammate, enemy);
        UnitAutomation.commanded(null, mine);

        assertFalse(UnitAutomation.teammates(mine.id), "свой приказ и приказ процессора - не тиммейт");
        assertFalse(UnitAutomation.teammates(enemy.id), "чужой командой автоматика и так не управляет");
    }

    @Test
    void marksAreCollectedWhileSettingIsOff(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        UnitAutomation.commanded(teammate, nova);
        assertFalse(UnitAutomation.teammates(nova.id));

        priority();
        assertTrue(UnitAutomation.teammates(nova.id), "включили позже - уже отданные приказы учтены");
    }

    @Test
    void ownOrderOrPossessionTakesTheUnitBack(){
        priority();
        Unit a = spawn(UnitTypes.nova, Team.sharded);
        Unit b = spawn(UnitTypes.nova, Team.sharded);
        Unit c = spawn(UnitTypes.nova, Team.sharded);
        for(Unit u : new Unit[]{a, b, c}) UnitAutomation.commanded(teammate, u);

        ManualControl.mark(new int[]{a.id});
        ManualControl.markStance(new int[]{b.id});
        player.unit(c);
        Events.fire(Trigger.update);

        assertFalse(UnitAutomation.teammates(a.id), "мой приказ");
        assertFalse(UnitAutomation.teammates(b.id), "моя стойка");
        assertFalse(UnitAutomation.teammates(c.id), "я в нём сижу");
    }

    @Test
    void toggleRunsBorrowersBeforeOwnersAndOnlyOnSwitchOff(){
        Seq<String> calls = new Seq<>();
        boolean[] active = {true};
        UnitAutomation.onPauseLast(() -> {
            if(active[0]) calls.add("owner");
        });
        UnitAutomation.onPause(() -> {
            if(active[0]) calls.add("borrower");
        });

        UnitAutomation.toggle();
        assertTrue(UnitAutomation.paused());
        assertEquals(Seq.with("borrower", "owner"), calls);

        calls.clear();
        UnitAutomation.toggle();
        assertFalse(UnitAutomation.paused());
        assertTrue(calls.isEmpty(), "при включении ничего не откатываем");
        active[0] = false; // слушатели в UnitAutomation остаются до конца прогона
    }

    @Test
    void restoreRules(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        Call.setUnitCommand(player, new int[]{nova.id}, UnitCommand.moveCommand);
        long sent = Time.millis() - 10_000L;

        assertTrue(UnitAutomation.stillOurs(nova, UnitCommand.moveCommand, sent, 2000L));
        assertFalse(UnitAutomation.stillOurs(nova, UnitCommand.repairCommand, sent, 2000L), "команду уже сменили");
        assertTrue(UnitAutomation.stillOurs(nova, UnitCommand.repairCommand, Time.millis(), 2000L), "приказ ещё в пути");
        UnitAutomation.handedBack(nova.id);
        assertTrue(UnitAutomation.stillOurs(nova, UnitCommand.repairCommand, sent, 2000L), "вернул другой участник выключения");

        ManualControl.mark(new int[]{nova.id});
        assertFalse(UnitAutomation.stillOurs(nova, UnitCommand.moveCommand, sent, 2000L), "игрок сам командовал после нас");
    }

    @Test
    void teammateUnitIsNeverRestored(){
        priority();
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        Call.setUnitCommand(teammate, new int[]{nova.id}, UnitCommand.moveCommand);

        assertFalse(UnitAutomation.stillOurs(nova, UnitCommand.moveCommand, Time.millis(), 2000L));
    }
}

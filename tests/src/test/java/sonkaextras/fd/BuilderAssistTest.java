package sonkaextras.fd;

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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * «Юниты помогают строителям» ({@link BuilderAssist}) на НАСТОЯЩЕМ движке (headless): кого переводит на assist, как
 * отдаёт назад, что не трогает. Команды идут через настоящий {@code Call.setUnitCommand} (без сети он применяется сразу).
 */
public class BuilderAssistTest{
    Player oldPlayer;
    long oldGrace;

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
        clearSettings();
        UnitClaims.clear();
        ManualControl.clear();
        UnitAutomation.clear();

        oldPlayer = player;
        Player p = Player.create();
        p.team(Team.sharded);
        p.unit(UnitTypes.alpha.create(Team.sharded));
        player = p;

        oldGrace = BuilderAssist.graceMs;
        BuilderAssist.graceMs = 0L; // в тесте «сети» нет: расхождение команды сразу считаем ручным
        // чистое состояние модуля: выключить и отпустить всех, кого взяли в прошлом тесте
        BuilderAssist.tick();
    }

    @AfterEach
    void cleanup(){
        Core.settings.put(BuilderAssist.key, false);
        BuilderAssist.tick();
        BuilderAssist.graceMs = oldGrace;
        player = oldPlayer;
        clearSettings();
        UnitClaims.clear();
        ManualControl.clear();
        UnitAutomation.clear();
    }

    void clearSettings(){
        Core.settings.remove(BuilderAssist.key);
        Core.settings.remove(UnitAutomation.pausedKey);
        Core.settings.remove(UnitAutomation.priorityKey);
        for(UnitType t : content.units()) Core.settings.remove("sonka-builderassist-" + t.name);
    }

    Unit spawn(UnitType type, Team team){
        Unit u = type.create(team);
        // без ядра лимит юнитов 0: add() тут же убил бы юнита (unitCapDeath), а нам нужен живой
        u.spawnedByCore = true;
        u.set(100f, 100f);
        u.add();
        return u;
    }

    UnitCommand command(Unit u){
        return ((CommandAI)u.controller()).currentCommand();
    }

    void enable(){
        Core.settings.put(BuilderAssist.key, true);
    }

    @Test
    void offByDefaultAndDefaultTypes(){
        assertFalse(BuilderAssist.enabled(), "по умолчанию выключено: тумблер перекомандует чужих юнитов");
        assertTrue(BuilderAssist.allowed(UnitTypes.nova), "нова помогает по умолчанию (как у GL)");
        assertTrue(BuilderAssist.allowed(UnitTypes.vela));
        assertFalse(BuilderAssist.allowed(UnitTypes.pulsar), "остальные включает sonka в окне");
    }

    @Test
    void listsBuilderTypesWithAssist(){
        var types = BuilderAssist.types();
        assertTrue(types.contains(UnitTypes.nova));
        assertTrue(types.contains(UnitTypes.vela));
        assertTrue(types.contains(UnitTypes.poly));
        assertFalse(types.contains(UnitTypes.dagger), "строить не умеет - в списке нечего делать");
    }

    @Test
    void switchedOffDoesNothing(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        UnitCommand before = command(nova);

        BuilderAssist.tick();

        assertSame(before, command(nova));
    }

    @Test
    void assignsOnlySelectedTypesOfOurTeam(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        Unit vela = spawn(UnitTypes.vela, Team.sharded);
        Unit pulsar = spawn(UnitTypes.pulsar, Team.sharded);
        Unit dagger = spawn(UnitTypes.dagger, Team.sharded);
        Unit enemy = spawn(UnitTypes.nova, Team.crux);
        assumeCommandable(nova);
        UnitCommand pulsarBefore = command(pulsar);

        enable();
        BuilderAssist.tick();

        assertSame(UnitCommand.assistCommand, command(nova));
        assertSame(UnitCommand.assistCommand, command(vela));
        assertSame(pulsarBefore, command(pulsar), "пульсар не отмечен - не трогаем");
        assertNotSame(UnitCommand.assistCommand, command(dagger), "боевой юнит не строитель");
        assertFalse(enemy.controller() instanceof CommandAI c && c.currentCommand() == UnitCommand.assistCommand, "чужая команда не наша");
    }

    @Test
    void newTypeEnabledInSettingsIsPickedUp(){
        Unit pulsar = spawn(UnitTypes.pulsar, Team.sharded);
        assumeCommandable(pulsar);
        enable();
        BuilderAssist.tick();
        assertNotSame(UnitCommand.assistCommand, command(pulsar));

        BuilderAssist.setType(UnitTypes.pulsar, true);
        BuilderAssist.tick();

        assertSame(UnitCommand.assistCommand, command(pulsar));
    }

    @Test
    void switchingOffGivesPreviousCommandBack(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        ((CommandAI)nova.controller()).command(UnitCommand.rebuildCommand);
        assumeTrue(command(nova) == UnitCommand.rebuildCommand, "нова умеет rebuild");

        enable();
        BuilderAssist.tick();
        assertSame(UnitCommand.assistCommand, command(nova));

        Core.settings.put(BuilderAssist.key, false);
        BuilderAssist.tick();

        assertSame(UnitCommand.rebuildCommand, command(nova), "вернули ту, что была до нас");
    }

    @Test
    void typeSwitchedOffIsReleasedWhileOthersStay(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        Unit vela = spawn(UnitTypes.vela, Team.sharded);
        assumeCommandable(nova);
        UnitCommand novaBefore = command(nova);

        enable();
        BuilderAssist.tick();
        BuilderAssist.setType(UnitTypes.nova, false);
        BuilderAssist.tick();

        assertSame(novaBefore, command(nova), "тип выключили - нова свободна");
        assertSame(UnitCommand.assistCommand, command(vela), "вела по-прежнему помогает");
    }

    @Test
    void handCommandedUnitIsLeftAlone(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        enable();
        BuilderAssist.tick();
        assertSame(UnitCommand.assistCommand, command(nova));

        // игрок сам увёл юнита с assist
        ((CommandAI)nova.controller()).command(UnitCommand.moveCommand);
        BuilderAssist.tick();
        BuilderAssist.tick();

        assertSame(UnitCommand.moveCommand, command(nova), "ручной приказ не перебивается");
    }

    @Test
    void graceKeepsUnitWhileCommandIsStillInFlight(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        BuilderAssist.graceMs = 60_000L;
        enable();
        BuilderAssist.tick();
        // «по сети приказ ещё не дошёл»: команда пока старая
        ((CommandAI)nova.controller()).command(UnitCommand.moveCommand);

        BuilderAssist.tick();

        assertSame(UnitCommand.moveCommand, command(nova), "в пределах паузы его ни перехватываем заново, ни считаем ручным");
        // как только пауза вышла, расхождение - ручной приказ, и юнита больше не берём
        BuilderAssist.graceMs = 0L;
        BuilderAssist.tick();
        BuilderAssist.tick();
        assertSame(UnitCommand.moveCommand, command(nova));
    }

    @Test
    void recentManualOrderOnFreshUnitIsRespected(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        ManualControl.mark(new int[]{nova.id});
        UnitCommand before = command(nova);

        enable();
        BuilderAssist.tick();

        assertSame(before, command(nova), "приказ игрока только что - не отбираем");
    }

    @Test
    void claimedUnitIsSkipped(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        UnitCommand before = command(nova);
        assertTrue(UnitClaims.claim(nova.id));

        enable();
        BuilderAssist.tick();

        assertSame(before, command(nova), "юнит под claim другой фичи (core-heal, poly-split) не наш");
    }

    @Test
    void unitAlreadyOnAssistIsNeverRestored(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        ((CommandAI)nova.controller()).command(UnitCommand.assistCommand);

        enable();
        BuilderAssist.tick();
        Core.settings.put(BuilderAssist.key, false);
        BuilderAssist.tick();

        assertSame(UnitCommand.assistCommand, command(nova), "assist был до нас - после выключения остаётся");
    }

    @Test
    void deadUnitsAreForgotten(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        enable();
        BuilderAssist.tick();
        nova.remove();

        assertDoesNotThrow(BuilderAssist::tick);
        Core.settings.put(BuilderAssist.key, false);
        assertDoesNotThrow(BuilderAssist::tick);
    }

    @Test
    void killSwitchGivesCommandBackAndKeepsOwnToggle(){
        Unit nova = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(nova);
        UnitCommand before = command(nova);
        enable();
        BuilderAssist.tick();
        assertSame(UnitCommand.assistCommand, command(nova));

        Core.settings.put(UnitAutomation.pausedKey, true);
        BuilderAssist.standDown();
        BuilderAssist.tick();

        assertSame(before, command(nova), "вернули прежнюю и не берём снова");
        assertTrue(BuilderAssist.enabled(), "собственный тумблер не трогаем");

        Core.settings.put(UnitAutomation.pausedKey, false);
        BuilderAssist.tick();
        assertSame(UnitCommand.assistCommand, command(nova), "после включения берём снова");
    }

    @Test
    void teammateUnitIsNotTakenAndNotRestored(){
        Core.settings.put(UnitAutomation.priorityKey, true);
        Player teammate = Player.create();
        teammate.team(Team.sharded);
        teammate.name("friend");
        Unit free = spawn(UnitTypes.nova, Team.sharded);
        Unit theirs = spawn(UnitTypes.nova, Team.sharded);
        assumeCommandable(free);
        Call.setUnitCommand(teammate, new int[]{theirs.id}, UnitCommand.moveCommand);

        enable();
        BuilderAssist.tick();
        assertSame(UnitCommand.moveCommand, command(theirs), "юнит тиммейта не берём");

        // тиммейт забрал уже взятого нами: при выключении прежнюю команду ему не навязываем
        Call.setUnitCommand(teammate, new int[]{free.id}, UnitCommand.assistCommand);
        Core.settings.put(BuilderAssist.key, false);
        BuilderAssist.tick();
        assertSame(UnitCommand.assistCommand, command(free));
    }

    /** Если у юнита в этом окружении не командный контроллер - тест не о чём. */
    void assumeCommandable(Unit u){
        assumeTrue(u.isCommandable(), "юнит команды игрока - с CommandAI");
    }
}

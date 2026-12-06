package sonkaextras.fd;

import arc.util.*;
import mindustry.content.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import org.junit.jupiter.api.*;
import test.ApplicationTests;

import static mindustry.Vars.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Решения о доверии к сети ({@link NetworkTrust}) на НАСТОЯЩЕМ движке (headless): чьи очереди строек принимаем, какие
 * планы пускаем, что может кнопка чата сервера. Сами обработчики ({@code Main.kt}, {@code NetworkChatButtons.kt}) - в игре.
 */
public class NetworkTrustTest{
    @BeforeAll
    public static void launch(){
        ApplicationTests.launchApplication(true);
    }

    @BeforeEach
    void setup(){
        Time.setDeltaProvider(() -> 1f);
        logic.reset();
        state.set(State.playing);
        Tiles tiles = world.resize(40, 40);
        world.beginMapLoad();
        tiles.fill();
        world.endMapLoad();
    }

    Player player(Team team){
        Player p = Player.create();
        p.team(team);
        return p;
    }

    @Test
    void onlyTeammatesAreTrusted(){
        Player me = player(Team.sharded);

        assertTrue(NetworkTrust.trustedSender(player(Team.sharded), me), "игрок своей команды");
        assertFalse(NetworkTrust.trustedSender(player(Team.crux), me), "чужая команда: подсунуть планы нельзя");
        assertFalse(NetworkTrust.trustedSender(me, me), "от самих себя не принимаем (эхо)");
    }

    @Test
    void unknownSenderIsNotTrusted(){
        Player me = player(Team.sharded);

        assertFalse(NetworkTrust.trustedSender(null, me), "отправителя нет в списке игроков (вышел или подделан id)");
        assertFalse(NetworkTrust.trustedSender(player(Team.sharded), null), "нас самих нет - нечему принимать");
    }

    @Test
    void deconstructionPlansAreRejected(){
        assertFalse(NetworkTrust.acceptablePlan(new BuildPlan(5, 5)), "BuildPlan(x, y) - разборка");
        BuildPlan place = new BuildPlan(5, 5, 0, Blocks.copperWall);
        assertFalse(place.breaking);
        assertTrue(NetworkTrust.acceptablePlan(place), "обычная постройка пускается");
    }

    @Test
    void junkPlansAreRejected(){
        assertFalse(NetworkTrust.acceptablePlan(null));
        assertFalse(NetworkTrust.acceptablePlan(new BuildPlan(5, 5, 0, Blocks.air)), "воздух - не постройка");

        BuildPlan outside = new BuildPlan(500, 500, 0, Blocks.copperWall);
        assertFalse(NetworkTrust.acceptablePlan(outside), "клетки нет на карте");
        BuildPlan negative = new BuildPlan(-1, 3, 0, Blocks.copperWall);
        assertFalse(NetworkTrust.acceptablePlan(negative));
        BuildPlan edge = new BuildPlan(39, 39, 0, Blocks.copperWall);
        assertTrue(NetworkTrust.acceptablePlan(edge), "последняя клетка карты ещё внутри");
    }

    @Test
    void clipboardTextIsCapped(){
        assertEquals("", NetworkTrust.clipboardText(null));
        assertEquals("hello", NetworkTrust.clipboardText("hello"));
        String exact = "a".repeat(NetworkTrust.maxClipboard);
        assertEquals(exact, NetworkTrust.clipboardText(exact));
        assertEquals(NetworkTrust.maxClipboard, NetworkTrust.clipboardText("a".repeat(100_000)).length(), "сервер не засунет в буфер мегабайты");
    }

    @Test
    void chatButtonSendsOnlyServerCommands(){
        assertTrue(NetworkTrust.isServerCommand("/votekick bob", "/"));
        assertTrue(NetworkTrust.isServerCommand("/sync", "/"));
        assertFalse(NetworkTrust.isServerCommand("!js Core.app.exit()", "/"), "клиентская команда по кнопке сервера не идёт");
        assertFalse(NetworkTrust.isServerCommand("hello", "/"), "обычный текст - не команда");
        assertFalse(NetworkTrust.isServerCommand("", "/"));
        assertFalse(NetworkTrust.isServerCommand(null, "/"));
        assertFalse(NetworkTrust.isServerCommand("/x", ""), "пустой префикс не пускает всё подряд");
        assertFalse(NetworkTrust.isServerCommand("/x", null));
    }

    @Test
    void chatButtonCannotSmuggleSeveralMessages(){
        assertFalse(NetworkTrust.isServerCommand("/help\n!js evil()", "/"));
        assertFalse(NetworkTrust.isServerCommand("/help\r!js evil()", "/"));
    }
}

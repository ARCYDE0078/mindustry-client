package qol.modulepanel;

import arc.func.Boolp;
import arc.scene.style.Drawable;
import arc.scene.ui.TextButton;
import arc.struct.ObjectMap;
import mi2u.MI2UVars;
import mi2u.game.FpsController;
import mi2u.io.SettingHandler;
import mindustry.gen.Icon;
import mindustry.ui.fragments.ChatFragment;

import static mindustry.Vars.*;

/**
 * Кнопки из «чужих» модов, у которых нет собственной плавающей панели с реестром {@link ModuleActions}:
 * <ul>
 *   <li>MI2U: Sync, DG (убрать призраки блоков), RB (пересобрать), FPS-контроль и все быстрые переключатели
 *   из выдвижной панели настроек MI2UI (скрыть обломки/юнитов/снаряды/здания, полоски HP, зоны и т.д.);</li>
 *   <li>Testing Utils: лечение, неуязвимость, режим песочницы, свет, заполнить/очистить ядро;</li>
 *   <li>сам клиент: цвет ника, градиент ника, аккаунты, личные сообщения.</li>
 * </ul>
 * Действия нигде не держат ссылок на моды: каждый клик/кадр читает состояние заново ({@code MI2UVars.mi2ui}
 * может быть null, пока мод не поднялся или выключен, - кнопка тогда серая, а не падает).
 */
final class ModBridgeActions{
    static final String MI2U = "qol.module-panel.group.mi2u";
    static final String TESTING = "qol.module-panel.group.testing";
    static final String CLIENT = ModulePanelFeature.CLIENT;

    /** Скрытые «мини-кнопки» CheckSetting MI2U: клик по ним проходит родной путь настройки (с её колбэком). */
    private static final ObjectMap<String, TextButton> miniButtons = new ObjectMap<>();

    private ModBridgeActions(){
    }

    static void init(){
        registerMi2u();
        registerTesting();
        registerClient();
    }

    // ───────────────────────────── MI2U ─────────────────────────────

    private static boolean mi2uUp(){
        return MI2UVars.mi2ui != null && MI2UVars.mi2ui.settings != null;
    }

    private static void registerMi2u(){
        Boolp up = ModBridgeActions::mi2uUp;

        //Sync: именно клиентский путь, как при вводе /sync в чат - он ставит ClientVars.syncing (иначе после синхронизации
        //клиент считает вход в игру новым и теряет планы стройки); сырой Call.sendChatMessage("/sync") этого не делает
        ModuleActions.action(MI2U, "mi2u-sync", "qol.module-panel.mi2u.sync", Icon.refresh,
            () -> state.isGame() && net.client(), () -> ChatFragment.handleClientCommand("/sync"));
        ModuleActions.action(MI2U, "mi2u-dg", "qol.module-panel.mi2u.dg", Icon.trash,
            () -> state.isGame() && !player.team().data().plans.isEmpty(), mi2u.MI2UFuncs::cleanGhostBlock);
        ModuleActions.action(MI2U, "mi2u-rb", "qol.module-panel.mi2u.rb", Icon.hammer,
            () -> state.isGame() && !player.team().data().plans.isEmpty(), mi2u.MI2UFuncs::unitRebuildBlocks);
        ModuleActions.toggle(MI2U, "mi2u-fps", "qol.module-panel.mi2u.fps", Icon.rotate,
            () -> FpsController.update, null, FpsController::toggle);

        //быстрые переключатели MI2UI (те же, что в её выдвижной панели настроек)
        check("disableWreck", Icon.eyeOff, up);
        check("disableUnit", Icon.units, up);
        check("disableBullet", Icon.effect, up);
        check("disableBuilding", Icon.production, up);
        check("enUnitHpBar", Icon.defense, up);
        check("enBlockHpBar", Icon.add, up);
        check("enUnitLogic", Icon.logic, up);
        check("enUnitPath", Icon.map, up);
        check("enDistributionReveal", Icon.zoom, up);
        check("drevealBridge", Icon.right, up);
        check("drevealJunction", Icon.commandRally, up);
        check("drevealUnloader", Icon.download, up);
        check("drevealInventory", Icon.paste, up);
        check("enPlayerCursor", Icon.players, up);
        check("enOverdriveZone", Icon.power, up);
        check("enMenderZone", Icon.hammer, up);
        check("enSpawnZone", Icon.warning, up);
        check("enTurretRangeZone", Icon.cancel, up);
    }

    /** Булева настройка MI2U как переключатель панели. */
    private static void check(String key, Drawable icon, Boolp up){
        ModuleActions.toggle(MI2U, "mi2u-set-" + key, "qol.module-panel.mi2u.set." + key, icon,
            () -> mi2uUp() && MI2UVars.mi2ui.settings.getBool(key), up, () -> clickCheck(key));
    }

    private static void clickCheck(String key){
        if(!mi2uUp()) return;
        if(!(MI2UVars.mi2ui.settings.getSetting(key) instanceof SettingHandler.CheckSetting ce)) return;
        TextButton b = miniButtons.get(key);
        if(b == null){
            b = ce.miniButton("");
            miniButtons.put(key, b);
        }
        b.fireClick();
    }

    // ─────────────────────────── Testing Utils ───────────────────────────

    private static void registerTesting(){
        Boolp inGame = () -> state.isGame();
        ModuleActions.action(TESTING, "tu-heal", "qol.module-panel.tu.heal", Icon.add, inGame, () -> testing.buttons.Health.heal(false));
        ModuleActions.action(TESTING, "tu-invincible", "qol.module-panel.tu.invincible", Icon.defense, inGame, () -> testing.buttons.Health.heal(true));
        ModuleActions.toggle(TESTING, "tu-sandbox", "qol.module-panel.tu.sandbox", Icon.units,
            () -> state.isGame() && state.rules.infiniteResources, inGame, testing.buttons.Sandbox::toggle);
        ModuleActions.toggle(TESTING, "tu-light", "qol.module-panel.tu.light", Icon.eye,
            () -> state.isGame() && state.rules.lighting, inGame, () -> state.rules.lighting = !state.rules.lighting);
        ModuleActions.action(TESTING, "tu-fillcore", "qol.module-panel.tu.fillcore", Icon.upload,
            () -> state.isGame() && player.core() != null, testing.buttons.Sandbox::fillCore);
        ModuleActions.action(TESTING, "tu-dumpcore", "qol.module-panel.tu.dumpcore", Icon.trash,
            () -> state.isGame() && player.core() != null, testing.buttons.Sandbox::dumpCore);
    }

    // ─────────────────────────────── клиент ───────────────────────────────

    private static void registerClient(){
        ModuleActions.action(CLIENT, "client-nickcolor", "qol.module-panel.client.nickcolor", Icon.pencil, null,
            () -> new sonkaextras.NickColorDialog().show());
        ModuleActions.action(CLIENT, "client-namegradient", "qol.module-panel.client.namegradient", Icon.effect, null,
            () -> new sonkaextras.NameGradientDialog().show());
        ModuleActions.action(CLIENT, "client-accounts", "qol.module-panel.client.accounts", Icon.players, null,
            sonkaextras.accounts.AccountsDialog::showPicker);
        ModuleActions.action(CLIENT, "client-dm", "qol.module-panel.client.dm", Icon.chat, null,
            qol.privatechat.PrivateChatFeature::toggleWindow);
    }
}

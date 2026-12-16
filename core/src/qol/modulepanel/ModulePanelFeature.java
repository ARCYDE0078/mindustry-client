package qol.modulepanel;

import mindustry.gen.Icon;
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable;
import qol.core.Feature;
import qol.ui.QolWindow;

import static mindustry.Vars.ui;

/**
 * Единая панель модулей (идея sonka, подсмотрена в другом клиенте): одно окно, на которое игрок сам кладёт нужные
 * кнопки из окон остальных модулей и задаёт им иконки и подписи. Сами кнопки поставляют окна модулей через
 * {@link ModuleActions}; здесь только окно и его включение.
 * <p>
 * Регистрируется в {@link qol.QolSuiteMod} последней: к моменту её {@link #init()} большинство окон уже
 * зарегистрировало свои кнопки. Hub строится ещё позже - для него и нужна пересборка панели по
 * {@link ModuleActions#version}.
 */
public class ModulePanelFeature implements Feature{
    /** Раздел каталога для кнопок самого клиента. */
    static final String CLIENT = "qol.module-panel.group.client";

    ModulePanelWindow window;

    @Override
    public String id(){
        return "module-panel";
    }

    @Override
    public String titleKey(){
        return "qol.feature.module-panel.title";
    }

    @Override
    public boolean hasWindow(){
        return true;
    }

    @Override
    public QolWindow window(){
        return window;
    }

    @Override
    public void init(){
        //кнопки самого клиента: у них нет своего окна модуля, но на панели они нужны (настройки, список хоткеев)
        ModuleActions.action(CLIENT, "client-settings", "qol.module-panel.client.settings", Icon.settings, null, () -> ui.settings.show());
        ModuleActions.action(CLIENT, "client-hotkeys", "qol.module-panel.client.hotkeys", Icon.book, null, sonkaextras.hotkeys.HotkeysDialog::open);
        ModuleActions.toggle(CLIENT, "client-unitauto", "client.sonka.unitauto.button", Icon.cancel,
            qol.core.UnitAutomation::paused, null, qol.core.UnitAutomation::toggle);
        //кнопки модов без собственной панели (MI2U: Sync/DG/RB/быстрые переключатели, Testing Utils) и свои команды игрока
        ModBridgeActions.init();
        CustomCommands.init();
        window = new ModulePanelWindow();
    }

    @Override
    public void buildSettings(SettingsTable table){
        //число колонок и размер кнопок меняются в самом редакторе панели (кнопка-карандаш в её заголовке)
    }
}

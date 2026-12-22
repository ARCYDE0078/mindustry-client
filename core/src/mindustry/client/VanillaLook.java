package mindustry.client;

import arc.*;
import arc.input.*;
import arc.input.KeyBind.*;
import arc.util.*;

import java.util.*;

/**
 * //sonka: «ванильный вид» - выключает добавленное клиентом и модами: интерфейс, рисование поверх мира, автоматику и
 * клавиши (для спидранов и прочих забегов «без модов»). Правило: спрятано = выключено, скрытых преимуществ не остаётся.
 * Это всё равно клиент, а не чистая игра: сборка и версия у него свои.
 *
 * <p>Флаг читается один раз при запуске (init из Vars.loadSettings): половину хуков и окон на лету не снять, поэтому
 * переключение идёт через перезапуск. Настройки подменяются только В ПАМЯТИ (arc.Settings.overrideValues на диск не
 * пишется), клавиши - тоже без save(), так что после выключения всё возвращается как было.
 */
public final class VanillaLook{
    public static final String key = "monolith-vanilla-look";

    /** Включён ли режим в ЭТОМ запуске. Писать только из init(). */
    public static boolean on;

    /** Клиентские галочки, при которых клиент что-то добавляет или делает: держим выключенными. */
    private static final String off = """
        activemodesdisplay allowinvturrets allowjoinany allyunitranges alwaysfullnumbers alwaysshowdropzone alwaysshowteams
        assumeunstrict autoboost automega automineongameover automineonpause autoohno autotransfer autotransfer-deposit
        autotransfer-drain autotransfer-draintocontainers autotransfer-fromcontainers autotransfer-fromcores autoupdate
        betterenemyblocktapping breakwarnings circleassist client-experimentals clientjoinleave coredeathalarm
        coredeathalarmrecap customnullunloader decreasedrift displayasuser drawallitems drawcursors drawdisplayborder
        drawpath editor-allowed-only enablechatlimit enemyunitranges fastrespawn forceallowschematics hidebannedblocks
        hidecursor hideminingbeam hideserversbydefault highlightclientmsg highlightcryptomsg highlighthoveredgraph
        highlightselectedgraph instantturn junctionflowratedirection logiclinkorder mineanything mobileui nostrafepenalty
        otherplansclick placementfragmentsearch plastaniumcrossbridges playerliststyle powerinfo powersplitwarnings
        processorconfigs alwaysdrawselectiontext autoresearch lodfade offheapmemorydisplay
        processorextrabuttons procshareserve removecorenukes rtsallcommands rtsallmineitems
        safemining selectionsizeoncursor showdomes showhiddenresources showidinjoinleave showmassdriverdistance
        showreactors showuserid swapmessageblock swapwaterextractor tracelogicunits trackcoreitems unitnoclip
        unitnoclipallies unitnoclipenemies unloaderview unlockallachievements viruswarnings voidwarnings zerodrift

        anti-grusha-enabled monolith-whatsnew-auto sonka-antisplash sonka-autobuild-shift sonka-bestdrillpick
        sonka-bridgelinkfix sonka-builderassist sonka-chain-warn sonka-chain-warn-end sonka-cliffeditor sonka-conveyorstairs
        sonka-cursormimic sonka-dbdeathinfo sonka-hideeffects sonka-lastcontroller sonka-lastcontroller-self
        sonka-linecrossings sonka-logiceditor sonka-minimap-ranges sonka-minimap-ranges-enemy
        sonka-oreadsorb sonka-polyai sonka-powergrid sonka-procdriver sonka-procref sonka-procstatus sonka-range-dedupe
        sonka-rewind-enabled sonka-rtsgroups sonka-smarttransparency sonka-sorticon sonka-threatradar
        sonka-threatradar-alert sonka-threatradar-attackchat sonka-threatradar-sound sonka-transportscan
        sonka-turretdrain-cyclone29 sonka-turretdrain-repair sonka-unit-teammate-priority sonka-unitauto-paused
        sonka-wave-autosave sonka-waveforecast sonka-waveforecast-warn sonka-wavehp sonka-wavepath sonka-zone-dps-fill
        sonka-zone-fill
        """;

    /** То, что в ванили всегда включено, а клиент даёт выключить или переделать. */
    private static final String enabled = """
        animatedshields clearchatonleave drawselectionvanilla drawwrecks enableunderwaterenv gameendpan lighting
        returnonmove showcutscenes showtoasts unitboosthold
        """;

    /** Ванильные клавиши; всё остальное (клиент и моды) в этом режиме не назначено. */
    private static final String vanillaKeys = """
        block_info block_select_01 block_select_02 block_select_03 block_select_04 block_select_05 block_select_06
        block_select_07 block_select_08 block_select_09 block_select_10 block_select_down block_select_left
        block_select_right block_select_up boost break_block cancel_orders category_next category_prev chat
        chat_history_next chat_history_prev chat_mode chat_scroll clear_building command_mode command_queue console control
        create_control_group debug_hitboxes deselect detach_camera diagonal_placement dropCargo fullscreen menu minimap
        mouse_move move_x move_y pan pause pause_building performance_metrics pick pickupCargo ping planet_map player_list
        rebuild_select research respawn rotate rotateplaced schematic_flip_x schematic_flip_y schematic_menu
        schematic_select screenshot select select_across_screen select_all_unit_factories select_all_units
        select_all_unit_transport skip_wave teleport_cursor toggle_block_status toggle_menus toggle_power_lines
        unit_command_assist unit_command_enter_payload unit_command_load_blocks unit_command_load_units
        unit_command_loop_payload unit_command_mine unit_command_move unit_command_rebuild unit_command_repair
        unit_command_unload_payload unit_stance_boost unit_stance_hold_fire unit_stance_hold_position unit_stance_patrol
        unit_stance_pursue_target unit_stance_ram zoom
        """;

    /** Настройки самой игры: остальное во вкладках «Игра», «Графика», «Звук» и «Разработка» добавил клиент. */
    private static final String vanillaSettings = """
        alwaysmusic musicvol sfxvol ambientvol saveinterval autotarget keyboard touchscreen communityservers savecreate
        blockreplace conveyorpathfinding hints backgroundpause buildautopause distinctcontrolgroups doubletapmine
        commandmodehold playerlimit uiEdgePadding uiscale screenshake bloomintensity bloomblur fpscap chatopacity
        lasersopacity unitlaseropacity bridgeopacity maxmagnificationmultiplierpercent minmagnificationmultiplierpercent
        vsync fullscreen landscape effects atmosphere drawlight destroyedblocks blockstatus playerchat coreitems minimap
        smoothcamera detach-camera position mouseposition fps playerindicators showpings showotherbuildplans indicators
        showweather animatedwater bloom pixelate linear skipcoreanimation hidedisplays logiclocalization macnotch console
        drawhitboxes showperformance modcrashdisable
        """;

    private static final Set<String> vanillaSettingSet = new HashSet<>(Arrays.asList(vanillaSettings.trim().split("\\s+")));
    private static final Set<String> vanillaKeySet = new HashSet<>(Arrays.asList(vanillaKeys.trim().split("\\s+")));

    private VanillaLook(){
    }

    /** Звать сразу после загрузки настроек и клавиш. */
    public static void init(){
        on = Core.settings.getBool(key, false);
        if(!on) return;

        try{
            HashMap<String, Object> values = Reflect.get(Settings.class, Core.settings, "overrideValues");
            values.putAll(overrides());
        }catch(Throwable e){
            //без подмены настроек режим стал бы обманкой (спрятано, но работает) - лучше не включать вовсе
            Log.err("Vanilla look is unavailable", e);
            on = false;
            return;
        }

        //клиент разрешает выделять схемы и снос до 1024 клеток, в игре - до 64
        mindustry.Vars.maxSchematicSize = 64;
        unbindKeys();
    }

    static Map<String, Object> overrides(){
        Map<String, Object> out = new HashMap<>();
        for(String name : off.trim().split("\\s+")) out.put(name, false);
        for(String name : enabled.trim().split("\\s+")) out.put(name, true);

        for(String name : new String[]{"spawntime", "traveltime", "transferrangeopacity", "hitboxopacity", "junctionview",
        "cursednesslevel", "automapvote", "minzoom", "mapautosave"}){
            out.put(name, 0);
        }
        //-1: расстояние «не дальше -1 клетки» не выполняется никогда, предупреждения о реакторах и т.п. молчат
        for(String name : new String[]{"reactorwarningdistance", "reactorsounddistance", "incineratorwarningdistance",
        "incineratorsounddistance", "slagwarningdistance", "slagsounddistance"}){
            out.put(name, -1);
        }
        for(String name : new String[]{"weatheropacity", "formationopacity", "sonka-scale-chat", "sonka-scale-coreitems",
        "sonka-scale-minimap", "sonka-scale-palette", "sonka-scale-waves", "beamdrillopacity", "schemalpha"}){
            out.put(name, 100);
        }
        out.put("processorstatementscale", 80); //80% от клиентских 512 = ванильная ширина

        for(String name : new String[]{"customlogotext", "gamejointext", "gamewintext", "gamelosetext", "menu-unit",
        "keybind1command", "keybind1shiftcommand", "keybind1ctrlcommand", "keybind1altcommand", "sonka-linerotate-blocks"}){
            out.put(name, "");
        }
        return out;
    }

    /** Вернуть ванильный текст тем строкам, которые клиент переписал. Звать после загрузки перевода. */
    public static void patchStrings(){
        if(!on) return;
        for(I18NBundle b = Core.bundle; b != null; b = b.getParent()){
            boolean ru = b.getLocale().getLanguage().equals("ru");
            restore(b, "memory", "Mem: {0}mb ({1} free)", "Mem: {0}mb");
            restore(b, "setting.fps.name", "Show FPS, Ping & Various Other Things", "Show FPS & Ping");
            restore(b, "block.target-dummy.name", "Target Buggy", "Target Dummy");
            if(ru) restore(b, "status.invincible.name", "Invincible", "Неуязвимость");
        }
    }

    private static void restore(I18NBundle bundle, String name, String client, String vanilla){
        if(client.equals(bundle.getProperties().get(name))) bundle.getProperties().put(name, vanilla);
    }

    public static boolean isVanillaSetting(String name){
        return vanillaSettingSet.contains(name);
    }

    public static boolean isVanillaKey(KeyBind bind){
        return vanillaKeySet.contains(bind.name);
    }

    /**
     * Что в игре зашито намертво (редактор карт), а клиент вынес в назначаемые клавиши: тут нужно ванильное сочетание,
     * а не «не назначено» - иначе пропали бы отмена и сохранение, а Input.modifierDown(..., true) вовсе счёл бы
     * неназначенный модификатор зажатым.
     */
    static Axis vanillaValue(String name){
        return switch(name){
            case "undo" -> combo(KeyCode.z, KeyCode.controlLeft);
            case "redo" -> combo(KeyCode.y, KeyCode.controlLeft);
            case "save" -> combo(KeyCode.s, KeyCode.controlLeft);
            case "editor_grid" -> combo(KeyCode.g, KeyCode.controlLeft);
            case "editor_alt_mode_modifier" -> combo(KeyCode.controlLeft);
            case "skip_modal" -> combo(KeyCode.shiftLeft);
            default -> combo(KeyCode.unset);
        };
    }

    private static Axis combo(KeyCode key, KeyCode... modifiers){
        Axis axis = new Axis(key);
        axis.modifiers = modifiers;
        return axis;
    }

    /** Снять все неванильные клавиши. Повторный вызов безопасен; нужен после перезагрузки настроек и новых биндов. */
    public static void unbindKeys(){
        if(!on) return;
        for(KeyBind bind : KeyBind.all){
            if(!isVanillaKey(bind)) bind.value = vanillaValue(bind.name);
        }
    }
}

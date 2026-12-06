package sonkaextras.fd;

import arc.*;
import mindustry.gen.*;
import sonkaextras.fd.polyai.*;

import static mindustry.Vars.*;

/**
 * Режим автопилота своего юнита («режим поли»): пока он включён, юнит игрока сам отстраивает разрушенное, лечит
 * повреждённые блоки, помогает строящим игрокам и в АФК уходит копать - порт {@link SelfBuilderAI} из клиента fk4b.
 * <p>
 * Это ПРО ТВОЙ ЮНИТ, а не про подчинённых поли (ими занимаются qol-функции poly-recall / assist-share), поэтому конфликтов
 * между ними нет. Пока режим включён, WASD и мышь юнитом не управляют - поэтому по умолчанию он выключен, а выключатель
 * вынесен и в HUD, и в окно функций клиента.
 */
public final class PolyAi{
    public static final String key = "sonka-polyai";

    /** Один мозг на всё время жизни клиента: его состояние (кого сопровождаем, свои планы) переживает смерть юнита. */
    public static final SelfBuilderAI ai = new SelfBuilderAI();

    private PolyAi(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }

    public static void toggle(){
        set(!enabled());
    }

    public static void set(boolean on){
        Core.settings.put(key, on);
        if(!on){
            //режим выключили: АФК-путь снимается, а запланированное мозгом из очереди убирается (свои планы игрока остаются)
            ai.stopAfk();
            ai.clearAiPlans();
        }
    }

    public static void showSettings(){
        PolySettingsDialog.instance.show();
    }

    /**
     * Вызывается из {@code DesktopInput.updateMovement} в начале кадра.
     *
     * @return {@code true} - движение и прицел этого кадра уже заданы, обычный ввод пропускается
     */
    public static boolean drive(Unit unit){
        if(!enabled() || unit == null || player == null) return false;
        //без стройки автопилоту нечего делать, а ввод юнита отнимать незачем (моно, флары и т.п.)
        if(player.dead() || !unit.canBuild()) return false;

        ai.unit(unit);
        if(ai.updateAfk()){
            //копку ведёт путь Navigation; здесь только не стрелять
            player.shooting = false;
            unit.controlWeapons(true, false);
            return true;
        }

        ai.updateMovement();
        boolean healing = ai.healing();
        if(healing){
            Building target = ai.healTarget;
            unit.aim(target.x, target.y);
            if(unit.type.faceTarget) unit.lookAt(target);
        }else if(unit.moving()){
            unit.lookAt(unit.vel().angle());
        }else{
            unit.lookAt(unit.prefRotation());
        }
        player.shooting = healing;
        unit.controlWeapons(true, healing);
        if(!healing) unit.aim(Core.input.mouseWorld());
        return true;
    }
}

package sonkaextras.fd;

import arc.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/**
 * «Прилипание к руде»: пока игрок УЖЕ добывает, цель добычи перескакивает на ближайший к юниту тайл с тем же предметом.
 * Другой ресурс не берётся и добыча сама не начинается. Порт {@code OreAdsorb} из клиента fk4b (ветка FD).
 * <p>
 * Отличия от оригинала: ключ {@code sonka-oreadsorb}, по умолчанию ВЫКЛЮЧЕНО (оригинал включает): фича двигает цель добычи
 * без участия руки, и тем, кто выбирает тайл вручную, это мешало бы; логика вынесена в {@link #step(Unit)} - её проверяет тест.
 */
public final class OreAdsorb{
    public static final String key = "sonka-oreadsorb";

    private OreAdsorb(){
    }

    public static boolean enabled(){
        return Core.settings.getBool(key, false);
    }

    public static void init(){
        Events.run(Trigger.update, () -> {
            if(!enabled() || state.isMenu() || player == null || Core.scene.hasMouse()) return;
            step(player.unit());
        });
    }

    /**
     * Один шаг: ближе к юниту тайл с тем же предметом в радиусе добычи - цель переключается на него.
     * @return {@code true}, если цель сменилась
     */
    static boolean step(Unit unit){
        if(unit == null || unit.mineTile == null) return false;
        Tile center = unit.tileOn();
        if(center == null) return false;
        //предмет определяет тайл, на который игрок нажал: дальше цель двигается только между жилами ЭТОГО предмета
        Item want = unit.getMineResult(unit.mineTile);
        if(want == null) return false;

        int radius = Math.max(1, (int)Math.ceil(unit.type.mineRange / 8f));
        boolean[] moved = {false};
        center.circle(radius, tile -> {
            Tile current = unit.mineTile;
            if(current == null || tile == current) return;
            Item next = unit.getMineResult(tile);
            if(next == want && unit.dst(current) > unit.dst(tile) && unit.validMine(tile) && unit.acceptsItem(next)){
                unit.mineTile = tile;
                moved[0] = true;
            }
        });
        return moved[0];
    }
}

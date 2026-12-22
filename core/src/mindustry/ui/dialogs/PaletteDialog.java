package mindustry.ui.dialogs;

import arc.func.*;
import arc.graphics.*;
import arc.scene.ui.*;
import arc.scene.ui.layout.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * Выбор цвета игрока (кнопка-квадрат рядом с ником в Join/Host). sonka: вместо 16 ванильных цветов - большая палитра
 * ({@link sonkaextras.NickPalette}: ванильные 16 первыми + 72 оттенка + серые) и кнопка «любой цвет» с пикером.
 * Сервер принимает любой цвет игрока ({@code NetServer}: {@code player.color.set(packet.color)}).
 */
public class PaletteDialog extends Dialog{
    private Cons<Color> cons;

    public PaletteDialog(){
        super("");
        build();
    }

    private void build(){
        if(mindustry.client.VanillaLook.on){
            buildVanilla();
            return;
        }
        Table grid = new Table();
        sonkaextras.NickPalette.grid(grid, player.color(), color -> {
            cons.get(color);
            hide();
        });
        cont.pane(grid).maxHeight(420f).get().setScrollingDisabled(true, false);
        cont.row();
        cont.button("@client.nickcolor.any", Icon.pick, () -> ui.picker.show(player.color(), false, color -> {
            cons.get(color);
            hide();
        })).height(54f).growX().padTop(6f);

        closeOnBack();
    }

    /** sonka: палитра самой игры. */
    private void buildVanilla(){
        cont.table(table -> {
            for(int i = 0; i < playerColors.length; i++){
                Color color = playerColors[i];

                ImageButton button = table.button(Tex.whiteui, mindustry.ui.Styles.squareTogglei, 34, () -> {
                    cons.get(color);
                    hide();
                }).size(48).get();
                button.setChecked(player.color().equals(color));
                button.getStyle().imageUpColor = color;

                if(i % 4 == 3){
                    table.row();
                }
            }
        });

        closeOnBack();
    }

    public void show(Cons<Color> cons){
        this.cons = cons;
        show();
    }
}

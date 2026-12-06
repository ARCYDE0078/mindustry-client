package mu;

import arc.Core;
import arc.assets.loaders.TextureLoader.TextureParameter;
import arc.func.Floatc;
import arc.func.Func;
import arc.func.Floatp;
import arc.graphics.Texture;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.Texture.TextureWrap;
import arc.graphics.g2d.TextureRegion;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.Image;
import arc.scene.ui.Slider;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Nullable;
import arc.util.Scaling;
import arc.util.Strings;
import mindustry.game.Rules;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import static mindustry.Vars.mobile;

/**
 * Выбор текстурного фона карты ({@code Rules.backgroundTexture}) и его параметров: масштаб,
 * замедление параллакса, смещение. Ваниль этих правил в редакторе не показывает - только JSON.
 * Сам фон рисует {@code Renderer.drawBackground} поверх «Empty»-клеток; здесь только правятся
 * поля {@link Rules}, как и в {@link PlanetBackgroundDialog}.
 * <p>
 * sonka: список текстур - закрытый ({@link BackgroundTextures}), превью - уменьшенная вся
 * картинка (u/v 0..1), без имитации тайлинга и параллакса: у общих текстур ({@code clouds.png}
 * ставится в Renderer с wrap=repeat) мы не трогаем состояние, чтобы не менять их вид в игре.
 */
public class BackgroundTextureDialog extends BaseDialog{
    private static final float defSpeed = 27000f, defScl = 1f, defOffset = 0.1f;

    private Rules rules;

    public BackgroundTextureDialog(){
        super("@rules.backgroundtexture");
        addCloseButton();
        buttons.button("@settings.reset", Icon.refresh, () -> {
            rules.backgroundSpeed = defSpeed;
            rules.backgroundScl = defScl;
            rules.backgroundOffsetX = rules.backgroundOffsetY = defOffset;
            build();
        }).get().setDisabled(() -> rules.backgroundTexture == null);
        shown(this::build);
        onResize(this::build);
    }

    public void show(Rules rules){
        this.rules = rules;
        show();
    }

    /**
     * Та же загрузка, что в Renderer.drawBackground (mirroredRepeat + linear) - ресурс общий,
     * так что фон в игре и превью делят одну текстуру. null, если файла нет или он не png.
     */
    private static @Nullable Texture load(String path){
        var assets = Core.assets;
        if(assets.isLoaded(path, Texture.class)) return assets.get(path, Texture.class);

        var file = assets.getFileHandleResolver().resolve(path);
        if(!file.exists() || !file.extEquals("png")) return null;

        var desc = assets.load(path, Texture.class, new TextureParameter(){{
            wrapU = wrapV = TextureWrap.mirroredRepeat;
            magFilter = minFilter = TextureFilter.linear;
        }});
        assets.finishLoadingAsset(desc);
        return assets.get(path, Texture.class);
    }

    private void pick(@Nullable String path){
        rules.backgroundTexture = path;
    }

    private void build(){
        cont.clear();

        //Renderer не рисует текстуру, если у планетного фона включён скайбокс - скажем об этом
        if(rules.planetBackground != null && rules.planetBackground.drawSkybox){
            cont.add("@rules.backgroundtexture.skybox").color(Pal.remove).wrap().width(420f).labelAlign(Align.center).padBottom(8f).row();
        }

        Seq<String> list = BackgroundTextures.available(p -> Core.assets.getFileHandleResolver().resolve(p).exists(), rules.backgroundTexture);
        int cols = mobile ? 2 : 3;

        cont.pane(grid -> {
            grid.defaults().size(150f, 150f).pad(4f);
            int i = 0;

            grid.button(b -> {
                b.add(new Image(Icon.cancel)).size(72f).row();
                b.add("@none");
            }, Styles.togglet, () -> pick(null)).update(b -> b.setChecked(rules.backgroundTexture == null));
            i++;

            for(String path : list){
                Texture tex = load(path);
                grid.button(b -> {
                    if(tex != null){
                        Image img = new Image(new TextureRegionDrawable(new TextureRegion(tex)));
                        img.setScaling(Scaling.fit);
                        b.add(img).size(96f).row();
                    }else{
                        //путь задан картой, а файла нет - покажем, а не спрячем
                        b.add(new Image(Icon.warning)).size(72f).row();
                    }
                    b.add(BackgroundTextures.label(path)).wrap().width(130f).labelAlign(Align.center);
                }, Styles.togglet, () -> pick(path)).update(b -> b.setChecked(path.equals(rules.backgroundTexture)));

                if(++i % cols == 0) grid.row();
            }
        }).growY().maxHeight(Core.graphics.getHeight() * 0.5f).row();

        cont.table(t -> {
            t.defaults().left().padTop(6f);
            slider(t, "@rules.backgroundtexture.scale", 0.1f, 8f, 0.05f, () -> rules.backgroundScl, v -> rules.backgroundScl = v, v -> Strings.fixed(v, 2));
            //«больше - медленнее, 0 - стоит на месте» (Rules.backgroundSpeed)
            slider(t, "@rules.backgroundtexture.speed", 0f, 100000f, 1000f, () -> rules.backgroundSpeed, v -> rules.backgroundSpeed = v,
            v -> v <= 0f ? Core.bundle.get("rules.backgroundtexture.fixed") : Strings.fixed(v / 1000f, 0) + "k");
            slider(t, "@rules.backgroundtexture.offsetx", 0f, 1f, 0.01f, () -> rules.backgroundOffsetX, v -> rules.backgroundOffsetX = v, v -> Strings.fixed(v, 2));
            slider(t, "@rules.backgroundtexture.offsety", 0f, 1f, 0.01f, () -> rules.backgroundOffsetY, v -> rules.backgroundOffsetY = v, v -> Strings.fixed(v, 2));
        }).padTop(10f).row();
    }

    private void slider(Table t, String label, float min, float max, float step, Floatp get, Floatc set, Func<Float, String> fmt){
        t.add(label).padRight(12f);
        t.slider(min, max, step, get.get(), set).width(mobile ? 200f : 260f).update((Slider s) -> s.setDisabled(rules.backgroundTexture == null));
        t.label(() -> fmt.get(get.get())).width(70f).padLeft(10f).row();
    }
}

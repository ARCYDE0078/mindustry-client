package mindustry.graphics;

import arc.math.*;

import static arc.Core.*;

public class Lod{
    private static final float threshold1 = 1.4f, threshold2 = 0.8f;
    private static final float fade = 0.2f;

    public static boolean disable = false;

    public static boolean l1 = true;
    public static float alpha1 = 1f;

    public static boolean l2 = true;
    public static float alpha2 = 1f;

    public static void update(){
        update(graphics.getWidth() / camera.width);
    }

    /** sonka (из fk4b): масштаб передаётся явно - у плавающей камеры (sonkaextras.fd.WatchWindows) свой буфер кадра, не экран. */
    public static void update(float scale){
        if(disable || !settings.getBool("lodfade", true)){
            l1 = l2 = true;
            alpha2 = alpha1 = 1f;
            return;
        }

        alpha1 = Mathf.clamp((scale - threshold1) / fade);
        alpha2 = Mathf.clamp((scale - threshold2) / fade);
        l1 = alpha1 >= 1/255f;
        l2 = alpha2 >= 1/255f;
    }
}

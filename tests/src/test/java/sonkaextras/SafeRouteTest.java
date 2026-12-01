package sonkaextras;

import arc.math.geom.*;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/** Безопасный маршрут между кругами-зонами: чистая геометрия, без движка. */
public class SafeRouteTest{
    static float[] a(float... v){
        return v;
    }

    /** Весь путь старт -> точки -> цель не заходит ни в один круг (с допуском 0,6 px), возвращает его длину. */
    static float check(float[] zx, float[] zy, float[] zr, float sx, float sy, float[] way, float gx, float gy){
        float px = sx, py = sy, len = 0f;
        for(int i = 0; i <= way.length / 2; i++){
            float x = i < way.length / 2 ? way[i * 2] : gx, y = i < way.length / 2 ? way[i * 2 + 1] : gy;
            for(int j = 0; j < zx.length; j++){
                float d = Intersector.distanceSegmentPoint(px, py, x, y, zx[j], zy[j]);
                assertTrue(d >= zr[j] - 0.6f, "отрезок " + i + " задевает круг " + j + ": " + d + " < " + zr[j]);
            }
            len += Mathf_dst(px, py, x, y);
            px = x;
            py = y;
        }
        return len;
    }

    static float Mathf_dst(float x1, float y1, float x2, float y2){
        return (float)Math.hypot(x2 - x1, y2 - y1);
    }

    @Test
    void clearLineNeedsNoWaypoints(){
        float[] w = SafeRoute.find(a(100), a(500), a(50), 1, 0, 0, 300, 0, 8, null);
        assertNotNull(w);
        assertEquals(0, w.length);
    }

    @Test
    void goesAroundOneCircleWithShortDetour(){
        float[] zx = a(150), zy = a(0), zr = a(60);
        float[] w = SafeRoute.find(zx, zy, zr, 1, 0, 0, 300, 0, 8, null);
        assertNotNull(w, "путь вокруг круга есть");
        assertTrue(w.length >= 2, "прямо нельзя - нужна хотя бы одна точка");
        float len = check(zx, zy, zr, 0, 0, w, 300, 0);
        assertTrue(len < 300 * 1.25f, "обход недалёкий: " + len);
    }

    @Test
    void goalInsideZoneHasNoRoute(){
        assertNull(SafeRoute.find(a(150), a(0), a(60), 1, 0, 0, 160, 10, 8, null));
    }

    @Test
    void startInsideZoneHasNoRoute(){
        assertNull(SafeRoute.find(a(0), a(0), a(60), 1, 10, 10, 300, 0, 8, null));
    }

    @Test
    void overlappingCirclesAreCircumventedAsOneBlob(){
        //два пересекающихся круга перекрывают дорогу; обход - по внешней границе объединения, не между ними
        float[] zx = a(150, 150), zy = a(-30, 30), zr = a(60, 60);
        float[] w = SafeRoute.find(zx, zy, zr, 2, 0, 0, 300, 0, 8, null);
        assertNotNull(w);
        float len = check(zx, zy, zr, 0, 0, w, 300, 0);
        assertTrue(len < 300 * 1.45f, "обход разумный: " + len);
    }

    @Test
    void wallOfCirclesForcesALongWayOrNoWay(){
        //стена из кругов поперёк дороги; обойти можно только вокруг её концов
        int n = 7;
        float[] zx = new float[n], zy = new float[n], zr = new float[n];
        for(int i = 0; i < n; i++){
            zx[i] = 150;
            zy[i] = -150 + i * 50;
            zr[i] = 40;
        }
        float[] w = SafeRoute.find(zx, zy, zr, n, 0, 0, 300, 0, 8, null);
        assertNotNull(w, "вокруг стены пройти можно");
        float len = check(zx, zy, zr, 0, 0, w, 300, 0);
        assertTrue(len > 300 * 1.3f, "дорога заметно длиннее прямой: " + len);
    }

    @Test
    void filterRejectingEveryNodeLeavesNoRoute(){
        assertNull(SafeRoute.find(a(150), a(0), a(60), 1, 0, 0, 300, 0, 8, (x, y) -> false));
    }

    @Test
    void tooManyWaypointsIsRejected(){
        //обход упирается в лимит промежуточных точек
        float[] zx = a(150), zy = a(0), zr = a(60);
        assertNull(SafeRoute.find(zx, zy, zr, 1, 0, 0, 300, 0, 0, null), "лимит 0 точек при обходе");
    }

    @Test
    void routeIsDeterministic(){
        float[] zx = a(150, 260), zy = a(10, -20), zr = a(60, 50);
        float[] w1 = SafeRoute.find(zx, zy, zr, 2, 0, 0, 400, 0, 8, null);
        float[] w2 = SafeRoute.find(zx, zy, zr, 2, 0, 0, 400, 0, 8, null);
        assertArrayEquals(w1, w2);
    }
}

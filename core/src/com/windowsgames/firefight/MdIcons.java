package com.windowsgames.firefight;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import java.util.HashMap;

/**
 * Material Design 1.x (2014-2016) icons drawn in code on a 24x24 viewport. The manager has no
 * AndroidX and no vector resource pipeline, so each glyph is a small set of stroked paths that
 * scale to the bounds of the drawable.
 */
final class MdIcons {

    private MdIcons() {
    }

    static final String MENU = "menu";
    static final String BACK = "arrow_back";
    static final String ADD = "add";
    static final String SEARCH = "search";
    static final String CLOSE = "close";
    static final String MORE = "more_vert";
    static final String UP = "arrow_upward";
    static final String DOWN = "arrow_downward";
    static final String DELETE = "delete";
    static final String CHECK = "check";
    static final String CHECK_CIRCLE = "check_circle";
    static final String WARNING = "warning";
    static final String ERROR = "error";
    static final String INFO = "info";
    static final String CHEVRON = "chevron_right";
    static final String PUBLIC = "public";
    static final String EXTENSION = "extension";
    static final String MAP = "map";
    static final String DESCRIPTION = "description";
    static final String FOLDER = "folder";
    static final String FOLDER_OPEN = "folder_open";
    static final String HELP = "help";
    static final String PERSON = "person";
    static final String CODE = "code";
    static final String COPY = "copy";
    static final String LINK = "link";
    static final String DRAG = "drag_handle";
    static final String LANGUAGE = "language";

    private static final class Shape {
        Path[] strokes;
        Path[] fills;
    }

    private static final HashMap<String, Shape> CACHE = new HashMap<String, Shape>();

    static Drawable icon(Context c, String name, int color, float sizeDp) {
        float d = c == null ? 1f : c.getResources().getDisplayMetrics().density;
        int px = Math.max(1, (int) (sizeDp * d + 0.5f));
        IconDrawable id = new IconDrawable(name, color);
        id.setBounds(0, 0, px, px);
        return id;
    }

    private static final class IconDrawable extends Drawable {
        private final String name;
        private int color;
        private ColorFilter filter;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconDrawable(String name, int color) {
            this.name = name;
            this.color = color;
            paint.setDither(true);
        }

        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) {
                return;
            }
            Shape s = shapeOf(name);
            float k = b.width() / 24f;
            int save = canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(k, k);
            paint.setColor(color);
            if (filter != null) {
                paint.setColorFilter(filter);
            }
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f);
            for (int i = 0; s.strokes != null && i < s.strokes.length; i++) {
                canvas.drawPath(s.strokes[i], paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
            for (int i = 0; s.fills != null && i < s.fills.length; i++) {
                canvas.drawPath(s.fills[i], paint);
            }
            canvas.restoreToCount(save);
        }

        public void setAlpha(int alpha) {
            color = (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
            invalidateSelf();
        }

        public void setColorFilter(ColorFilter cf) {
            filter = cf;
            invalidateSelf();
        }

        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static Path p(String... cmds) {
        Path path = new Path();
        float cx = 0;
        float cy = 0;
        for (int i = 0; i < cmds.length; i++) {
            String c = cmds[i];
            if ("M".equals(c)) {
                cx = f(cmds[++i]);
                cy = f(cmds[++i]);
                path.moveTo(cx, cy);
            } else if ("L".equals(c)) {
                cx = f(cmds[++i]);
                cy = f(cmds[++i]);
                path.lineTo(cx, cy);
            } else if ("C".equals(c)) {
                float x1 = f(cmds[++i]);
                float y1 = f(cmds[++i]);
                float x2 = f(cmds[++i]);
                float y2 = f(cmds[++i]);
                cx = f(cmds[++i]);
                cy = f(cmds[++i]);
                path.cubicTo(x1, y1, x2, y2, cx, cy);
            } else if ("Q".equals(c)) {
                float x1 = f(cmds[++i]);
                float y1 = f(cmds[++i]);
                cx = f(cmds[++i]);
                cy = f(cmds[++i]);
                path.quadTo(x1, y1, cx, cy);
            } else if ("Z".equals(c)) {
                path.close();
            }
        }
        return path;
    }

    private static float f(String s) {
        return Float.parseFloat(s);
    }

    private static Path circle(float cx, float cy, float r) {
        Path path = new Path();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        return path;
    }

    private static Path dot(float cx, float cy, float r) {
        return circle(cx, cy, r);
    }

    private static Shape shapeOf(String name) {
        Shape hit = CACHE.get(name);
        if (hit != null) {
            return hit;
        }
        Shape s = new Shape();
        if (MENU.equals(name)) {
            s.strokes = new Path[]{p("M", "3", "6", "L", "21", "6"), p("M", "3", "12", "L", "21", "12"),
                    p("M", "3", "18", "L", "21", "18")};
        } else if (BACK.equals(name)) {
            s.strokes = new Path[]{p("M", "20", "12", "L", "5", "12"), p("M", "12", "5", "L", "5", "12", "L", "12", "19")};
        } else if (ADD.equals(name)) {
            s.strokes = new Path[]{p("M", "12", "5", "L", "12", "19"), p("M", "5", "12", "L", "19", "12")};
        } else if (SEARCH.equals(name)) {
            s.strokes = new Path[]{circle(10.5f, 10.5f, 6.5f), p("M", "15.4", "15.4", "L", "20.5", "20.5")};
        } else if (CLOSE.equals(name)) {
            s.strokes = new Path[]{p("M", "6", "6", "L", "18", "18"), p("M", "18", "6", "L", "6", "18")};
        } else if (MORE.equals(name)) {
            s.fills = new Path[]{dot(12f, 5f, 2f), dot(12f, 12f, 2f), dot(12f, 19f, 2f)};
        } else if (UP.equals(name)) {
            s.strokes = new Path[]{p("M", "12", "20", "L", "12", "5"), p("M", "5", "12", "L", "12", "5", "L", "19", "12")};
        } else if (DOWN.equals(name)) {
            s.strokes = new Path[]{p("M", "12", "4", "L", "12", "19"), p("M", "5", "12", "L", "12", "19", "L", "19", "12")};
        } else if (DELETE.equals(name)) {
            s.strokes = new Path[]{p("M", "5", "7", "L", "19", "7"), p("M", "9", "4", "L", "15", "4"),
                    p("M", "7", "7", "L", "7", "20", "L", "17", "20", "L", "17", "7"),
                    p("M", "10.5", "10", "L", "10.5", "17"), p("M", "13.5", "10", "L", "13.5", "17")};
        } else if (CHECK.equals(name)) {
            s.strokes = new Path[]{p("M", "5", "12.5", "L", "10", "17.5", "L", "19", "7")};
        } else if (CHECK_CIRCLE.equals(name)) {
            s.strokes = new Path[]{circle(12f, 12f, 9f), p("M", "7.5", "12.3", "L", "10.7", "15.5", "L", "16.5", "9.2")};
        } else if (WARNING.equals(name)) {
            s.strokes = new Path[]{p("M", "12", "3.5", "L", "22", "20", "L", "2", "20", "Z"),
                    p("M", "12", "9.5", "L", "12", "14.5")};
            s.fills = new Path[]{dot(12f, 17.3f, 1.2f)};
        } else if (ERROR.equals(name)) {
            s.strokes = new Path[]{circle(12f, 12f, 9f), p("M", "12", "7", "L", "12", "13")};
            s.fills = new Path[]{dot(12f, 16.6f, 1.2f)};
        } else if (INFO.equals(name)) {
            s.strokes = new Path[]{circle(12f, 12f, 9f), p("M", "12", "11", "L", "12", "17")};
            s.fills = new Path[]{dot(12f, 7.6f, 1.2f)};
        } else if (CHEVRON.equals(name)) {
            s.strokes = new Path[]{p("M", "9", "5", "L", "16", "12", "L", "9", "19")};
        } else if (PUBLIC.equals(name)) {
            s.strokes = new Path[]{circle(12f, 12f, 9f), p("M", "3", "12", "L", "21", "12"),
                    p("M", "12", "3", "C", "15", "6", "15", "18", "12", "21"),
                    p("M", "12", "3", "C", "9", "6", "9", "18", "12", "21")};
        } else if (LANGUAGE.equals(name)) {
            s.strokes = new Path[]{circle(12f, 12f, 9f), p("M", "3", "12", "L", "21", "12"),
                    p("M", "12", "3", "C", "8.5", "7", "8.5", "17", "12", "21"),
                    p("M", "12", "3", "C", "15.5", "7", "15.5", "17", "12", "21"),
                    p("M", "5", "8", "L", "19", "8"), p("M", "5", "16", "L", "19", "16")};
        } else if (EXTENSION.equals(name)) {
            // 0.2.2: the filled Material "extension" puzzle piece. The old outline glyph (a U
            // shape with two circles) read as a photo placeholder inside the round badge.
            s.fills = new Path[]{p("M", "20.5", "11", "L", "19", "11", "L", "19", "7",
                    "C", "19", "5.9", "18.1", "5", "17", "5", "L", "13", "5", "L", "13", "3.5",
                    "C", "13", "2.12", "11.88", "1", "10.5", "1",
                    "C", "9.12", "1", "8", "2.12", "8", "3.5", "L", "8", "5", "L", "4", "5",
                    "C", "2.9", "5", "2.01", "5.9", "2.01", "7", "L", "2.01", "10.8",
                    "L", "3.5", "10.8",
                    "C", "4.99", "10.8", "6.2", "12.01", "6.2", "13.5",
                    "C", "6.2", "14.99", "4.99", "16.2", "3.5", "16.2",
                    "L", "2", "16.2", "L", "2", "20",
                    "C", "2", "21.1", "2.9", "22", "4", "22", "L", "7.8", "22", "L", "7.8", "20.5",
                    "C", "7.8", "19.01", "9.01", "17.8", "10.5", "17.8",
                    "C", "11.99", "17.8", "13.2", "19.01", "13.2", "20.5",
                    "L", "13.2", "22", "L", "17", "22",
                    "C", "18.1", "22", "19", "21.1", "19", "20", "L", "19", "16",
                    "L", "20.5", "16",
                    "C", "21.88", "16", "23", "14.88", "23", "13.5",
                    "C", "23", "12.12", "21.88", "11", "20.5", "11", "Z")};
        } else if (MAP.equals(name)) {
            s.strokes = new Path[]{p("M", "3", "6", "L", "8", "4", "L", "16", "8", "L", "21", "6",
                    "L", "21", "18", "L", "16", "20", "L", "8", "16", "L", "3", "18", "Z"),
                    p("M", "8", "4", "L", "8", "16"), p("M", "16", "8", "L", "16", "20")};
        } else if (DESCRIPTION.equals(name)) {
            s.strokes = new Path[]{p("M", "6", "3", "L", "14", "3", "L", "19", "8", "L", "19", "21",
                    "L", "6", "21", "Z"), p("M", "14", "3", "L", "14", "8", "L", "19", "8"),
                    p("M", "9", "12.5", "L", "16", "12.5"), p("M", "9", "16.5", "L", "16", "16.5")};
        } else if (FOLDER.equals(name)) {
            s.strokes = new Path[]{p("M", "3", "6", "L", "10", "6", "L", "12", "8", "L", "21", "8",
                    "L", "21", "19", "L", "3", "19", "Z")};
        } else if (FOLDER_OPEN.equals(name)) {
            s.strokes = new Path[]{p("M", "3", "7", "L", "10", "7", "L", "12", "9", "L", "19", "9",
                    "L", "19", "12"), p("M", "3", "19", "L", "6", "11", "L", "22", "11", "L", "19", "19", "Z")};
        } else if (HELP.equals(name)) {
            s.strokes = new Path[]{circle(12f, 12f, 9f),
                    p("M", "9.2", "9.5", "C", "9.5", "7.6", "11", "6.8", "12.4", "6.9",
                            "C", "14.2", "7", "15", "8.3", "14.8", "9.6",
                            "C", "14.5", "11.4", "12", "11.6", "12", "13.6")};
            s.fills = new Path[]{dot(12f, 16.6f, 1.2f)};
        } else if (PERSON.equals(name)) {
            s.strokes = new Path[]{circle(12f, 8f, 4f), p("M", "4", "20", "Q", "4", "14", "12", "14",
                    "Q", "20", "14", "20", "20")};
        } else if (CODE.equals(name)) {
            s.strokes = new Path[]{p("M", "8", "7", "L", "3", "12", "L", "8", "17"),
                    p("M", "16", "7", "L", "21", "12", "L", "16", "17"), p("M", "13.5", "5", "L", "10.5", "19")};
        } else if (COPY.equals(name)) {
            s.strokes = new Path[]{p("M", "9", "9", "L", "20", "9", "L", "20", "20", "L", "9", "20", "Z"),
                    p("M", "15", "5", "L", "4", "5", "L", "4", "16")};
        } else if (LINK.equals(name)) {
            s.strokes = new Path[]{p("M", "10.5", "13.5", "C", "12", "15", "14.5", "15", "16", "13.5",
                    "L", "19", "10.5", "C", "20.4", "9", "20.4", "6.8", "19", "5.4",
                    "C", "17.5", "4", "15.3", "4", "14", "5.4", "L", "12.5", "7"),
                    p("M", "13.5", "10.5", "C", "12", "9", "9.5", "9", "8", "10.5",
                            "L", "5", "13.5", "C", "3.6", "15", "3.6", "17.2", "5", "18.6",
                            "C", "6.5", "20", "8.7", "20", "10", "18.6", "L", "11.5", "17")};
        } else if (DRAG.equals(name)) {
            s.strokes = new Path[]{p("M", "5", "9", "L", "19", "9"), p("M", "5", "15", "L", "19", "15")};
        } else {
            s.fills = new Path[]{dot(12f, 12f, 2f)};
        }
        CACHE.put(name, s);
        return s;
    }
}

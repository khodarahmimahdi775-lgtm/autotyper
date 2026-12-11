package com.autotyper;
import android.accessibilityservice.*;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.Toast;
import java.util.*;
import java.util.concurrent.*;
public class TypeService extends AccessibilityService {
 static volatile TypeService instance;
 private volatile boolean running = false;
 private volatile int gen = 0;
 private final Random rnd = new Random();
 private final Handler ui = new Handler(Looper.getMainLooper());
 private volatile String armedText = null;
 private volatile int armedCps = 6;
 private volatile int spaceSeen = 0;
 private Rect kbBounds = null;
 private volatile long ignoreUntil = 0;
 private final Map<String, Rect> keys = new HashMap<String, Rect>();
 protected void onServiceConnected() { instance = this; }
 public boolean onUnbind(Intent i) {
  running = false;
  instance = null;
  return super.onUnbind(i);
 }
 public void onAccessibilityEvent(AccessibilityEvent e) {
  if (e.getEventType() != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) return;
  CharSequence pkg = e.getPackageName();
  if (pkg != null && pkg.toString().equals("com.autotyper")) return;
  if (e.getAddedCount() != 1 || e.getRemovedCount() != 0) return;
  List<CharSequence> tl = e.getText();
  if (tl == null || tl.isEmpty()) return;
  CharSequence t = tl.get(0);
  int idx = e.getFromIndex();
  if (t == null || idx < 0 || idx >= t.length() || t.charAt(idx) != ' ') return;
  if (System.currentTimeMillis() < ignoreUntil) return;
  if (running) {
   spaceSeen++;
  } else if (armedText != null) {
   String tx = armedText;
   armedText = null;
   startTyping(tx, armedCps);
  }
 }
 public void onInterrupt() { running = false; }
 protected boolean onKeyEvent(KeyEvent ev) {
  if (running && ev.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN) {
   if (ev.getAction() == KeyEvent.ACTION_DOWN) {
    running = false;
    toast("متوقف شد");
   }
   return true;
  }
  return false;
 }
 void arm(String text, int cps) {
  running = false;
  gen++;
  armedText = text;
  armedCps = cps;
 }
 void startTyping(final String text, final int cps) {
  final int my = ++gen;
  ignoreUntil = System.currentTimeMillis() + 600;
  running = true;
  new Thread(new Runnable() {
   public void run() { typeAll(text, cps, my); }
  }).start();
 }
 private void typeAll(String text, int cps, int my) {
  if (findKeyboardRoot() == null) {
   toast("کیبورد باز نیست. روی کادر متن بزن تا کیبورد بیاد");
   running = false;
   return;
  }
  sleepMs(400);
  buildKeys();
  String base = fieldText();
  StringBuilder exp = base == null ? null : new StringBuilder(base);
  int maxStrokes = Math.min(12, GestureDescription.getMaxStrokeCount());
  int i = 0, missed = 0;
  while (i < text.length() && running && gen == my) {
   Rect nb = keyboardBounds();
   if (nb == null) {
    running = false;
    toast("کیبورد بسته شد؛ تایپ متوقف شد");
    break;
   }
   if (!nb.equals(kbBounds)) buildKeys();
   GestureDescription.Builder gb = new GestureDescription.Builder();
   int count = 0, planned = 0;
   long t = 0;
   boolean rebuilt = false;
   String sampleCh = null;
   Rect sampleRect = null;
   while (i < text.length() && count < maxStrokes && t < 1200) {
    int cp = text.codePointAt(i);
    i += Character.charCount(cp);
    String ch = new String(Character.toChars(cp));
    if (ch.equals("\r")) continue;
    if (exp != null) exp.append(ch);
    Rect r = lookup(ch);
    if (r == null && !rebuilt) {
     buildKeys();
     rebuilt = true;
     r = lookup(ch);
    }
    double interval = (1000.0 / Math.max(1, cps)) * (0.6 + rnd.nextDouble() * 0.8);
    if (rnd.nextInt(20) == 0) interval += 150 + rnd.nextInt(250);
    if (interval < 50.0) interval = 50.0;
    if (r == null) {
     missed++;
    } else {
     float fx = ch.equals(" ") ? (0.35f + 0.3f * rnd.nextFloat()) : (0.25f + 0.5f * rnd.nextFloat());
     float x = r.left + r.width() * fx;
     float y = r.top + r.height() * (0.25f + 0.5f * rnd.nextFloat());
     Path p = new Path();
     p.moveTo(x, y);
     long dur = Math.max(15L, Math.min(25L + rnd.nextInt(30), (long) (interval * 0.7)));
     if (!ch.equals(" ") && !ch.equals("\n")) {
      sampleCh = ch;
      sampleRect = r;
     }
     gb.addStroke(new GestureDescription.StrokeDescription(p, t, dur));
     count++;
     if (ch.equals(" ")) planned++;
    }
    t += (long) interval;
   }
   spaceSeen = 0;
   long startAt = System.currentTimeMillis();
   if (count > 0) {
    final CountDownLatch l = new CountDownLatch(1);
    boolean ok = dispatchGesture(gb.build(), new GestureResultCallback() {
     public void onCompleted(GestureDescription d) { l.countDown(); }
     public void onCancelled(GestureDescription d) { l.countDown(); }
    }, ui);
    if (ok) {
     try { l.await(t + 2000, TimeUnit.MILLISECONDS); } catch (InterruptedException e) {}
    }
   } else {
    sleepMs(t);
   }
   sleepMs(120);
   if (!running || gen != my) break;
   if (spaceSeen > planned) {
    running = false;
    toast("متوقف شد");
    break;
   }
   if (exp != null) {
    String want = exp.toString();
    String after = fieldText();
    for (int w = 0; w < 5 && after != null && !after.equals(want) && running && gen == my; w++) {
     sleepMs(80);
     after = fieldText();
    }
    if (after != null && !after.equals(want)) {
     ignoreUntil = System.currentTimeMillis() + 400;
     setFieldText(want);
    }
   }
   if (sampleCh != null && !layoutOk(sampleCh, sampleRect)) {
    buildKeys();
    recover(sampleCh);
   }
   long left = t - (System.currentTimeMillis() - startAt);
   if (left > 0) sleepMs(left);
  }
  if (running && gen == my) {
   running = false;
   toast(missed == 0 ? "تمام شد" : "تمام شد؛ " + missed + " حرف از کیبورد پیدا نشد");
  }
 }
 private boolean layoutOk(String ch, Rect expected) {
  AccessibilityNodeInfo root = findKeyboardRoot();
  if (root == null) return false;
  List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByText(ch);
  if (l == null) return false;
  for (AccessibilityNodeInfo n : l) {
   Rect b = new Rect();
   n.getBoundsInScreen(b);
   if (b.equals(expected)) return true;
  }
  return false;
 }
 private void recover(String ch) {
  for (int k = 0; k < 2 && lookup(ch) == null; k++) {
   Rect g = keys.get("globe");
   if (g == null) return;
   tap(g);
   sleepMs(400);
   buildKeys();
  }
 }
 private Rect keyboardBounds() {
  List<AccessibilityWindowInfo> ws = getWindows();
  if (ws == null) return null;
  Rect best = null;
  long bestArea = -1;
  for (AccessibilityWindowInfo w : ws) {
   if (w.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
   Rect wb = new Rect();
   w.getBoundsInScreen(wb);
   long a = (long) wb.width() * wb.height();
   if (a > bestArea) {
    best = wb;
    bestArea = a;
   }
  }
  return best;
 }
 private void buildKeys() {
  keys.clear();
  kbBounds = keyboardBounds();
  AccessibilityNodeInfo root = findKeyboardRoot();
  if (root != null) collect(root);
 }
 private void collect(AccessibilityNodeInfo n) {
  if (n == null) return;
  if (n.isVisibleToUser()) {
   Rect r = new Rect();
   n.getBoundsInScreen(r);
   if (r.width() > 0 && r.height() > 0) {
    String t = norm(n.getText());
    String d = norm(n.getContentDescription());
    if (t.equals("space") || d.equals("space") || d.equals("space key")
      || t.contains("فاصله") || d.contains("فاصله")) {
     put(" ", r);
    }
    if (isEnterName(t) || isEnterName(d)) put("\n", r);
    if (d.contains("language") || d.contains("زبان") || d.contains("globe")
      || d.contains("switch keyboard") || d.contains("next keyboard")) {
     put("globe", r);
    }
    int maxW = getResources().getDisplayMetrics().widthPixels / 3;
    if (r.width() <= maxW) {
     if (t.codePointCount(0, t.length()) == 1) put(t, r);
     if (d.codePointCount(0, d.length()) == 1) put(d, r);
    }
   }
  }
  for (int k = 0; k < n.getChildCount(); k++) collect(n.getChild(k));
 }
 private boolean isEnterName(String x) {
  if (x.isEmpty()) return false;
  return x.equals("enter") || x.equals("return") || x.equals("new line") || x.equals("newline")
    || x.equals("go") || x.equals("send") || x.equals("next") || x.equals("done")
    || x.equals("search") || x.contains("اینتر") || x.contains("خط جدید")
    || x.contains("ارسال") || x.contains("بعدی") || x.contains("جستجو");
 }
 private void put(String k, Rect r) {
  Rect old = keys.get(k);
  if (old == null || r.centerY() > old.centerY()) keys.put(k, r);
 }
 private Rect lookup(String ch) {
  String k = (ch.equals(" ") || ch.equals("\n")) ? ch : norm(ch);
  if (k.isEmpty()) return null;
  return keys.get(k);
 }
 private AccessibilityNodeInfo findKeyboardRoot() {
  List<AccessibilityWindowInfo> ws = getWindows();
  if (ws == null) return null;
  AccessibilityNodeInfo best = null;
  long bestArea = -1;
  for (AccessibilityWindowInfo w : ws) {
   if (w.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
   Rect wb = new Rect();
   w.getBoundsInScreen(wb);
   long a = (long) wb.width() * wb.height();
   AccessibilityNodeInfo r = w.getRoot();
   if (r != null && a > bestArea) {
    best = r;
    bestArea = a;
   }
  }
  return best;
 }
 private String norm(CharSequence s) {
  if (s == null) return "";
  return s.toString().trim().toLowerCase()
    .replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", "");
 }
 private void tap(Rect b) {
  float x = b.left + b.width() * (0.25f + 0.5f * rnd.nextFloat());
  float y = b.top + b.height() * (0.25f + 0.5f * rnd.nextFloat());
  Path p = new Path();
  p.moveTo(x, y);
  long dur = 40 + rnd.nextInt(60);
  GestureDescription g = new GestureDescription.Builder()
    .addStroke(new GestureDescription.StrokeDescription(p, 0, dur)).build();
  final CountDownLatch l = new CountDownLatch(1);
  boolean ok = dispatchGesture(g, new GestureResultCallback() {
   public void onCompleted(GestureDescription d) { l.countDown(); }
   public void onCancelled(GestureDescription d) { l.countDown(); }
  }, ui);
  if (ok) {
   try { l.await(1, TimeUnit.SECONDS); } catch (InterruptedException e) {}
  }
 }
 private String fieldText() {
  AccessibilityNodeInfo f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
  if (f == null) return null;
  CharSequence c = f.getText();
  if (Build.VERSION.SDK_INT >= 26 && f.isShowingHintText()) c = null;
  return c == null ? "" : c.toString();
 }
 private void setFieldText(String t) {
  AccessibilityNodeInfo f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
  if (f == null) return;
  Bundle b = new Bundle();
  b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t);
  f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
 }
 private void sleepMs(long ms) {
  try { Thread.sleep(ms); } catch (InterruptedException e) {}
 }
 private void toast(final String m) {
  ui.post(new Runnable() {
   public void run() { Toast.makeText(TypeService.this, m, Toast.LENGTH_LONG).show(); }
  });
 }
       }
                                                

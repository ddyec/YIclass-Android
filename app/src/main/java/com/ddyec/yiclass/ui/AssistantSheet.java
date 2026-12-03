package com.ddyec.yiclass.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.*;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import androidx.activity.ComponentDialog;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.ddyec.yiclass.R;
import com.ddyec.yiclass.ai.AssistantClient;
import com.ddyec.yiclass.core.*;
import com.ddyec.yiclass.data.*;
import com.ddyec.yiclass.importer.PdfImporter;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

final class AssistantSheet {
  private static final DateTimeFormatter HISTORY_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm");
  private static final Interpolator EASE_OUT_SHEET = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
  private static final Interpolator EASE_IN_SHEET = new PathInterpolator(0.32f, 0f, 0.67f, 0f);
  private static final Interpolator EASE_SCRIM = new PathInterpolator(0.2f, 0f, 0f, 1f);

  private final MainActivity a;
  private final AssistantHistoryStore historyStore;
  private AssistantHistoryStore.Conversation conversation;
  private AssistantClient.Attachment pendingAttachment;
  private Bitmap pendingThumbnail;
  private List<Item> lastUndoSnapshot;
  private int lastUndoMessageIndex = -1;

  private ComponentDialog dialog;
  private View scrimView;
  private LinearLayout sheetRoot;
  private ScrollView messageScroll;
  private LinearLayout messagesBox;
  private LinearLayout emptyState;
  private LinearLayout attachmentBar;
  private EditText input;
  private FrameLayout sendBtn;
  private View historyBtn;

  private boolean busy = false;
  private boolean dismissing = false;
  private String activeRequestId = "";

  AssistantSheet(MainActivity a) {
    this.a = a;
    this.historyStore = new AssistantHistoryStore(a);
    this.conversation = new AssistantHistoryStore.Conversation();
  }

  Dialog show() {
    dismissing = false;
    dialog = new ComponentDialog(a, R.style.Theme_YIClass_AssistantDialog);
    Window window = dialog.getWindow();
    if (window != null) {
      WindowCompat.setDecorFitsSystemWindows(window, false);
      window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
      window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    View content = buildRootView();
    dialog.setContentView(content);
    dialog
        .getOnBackPressedDispatcher()
        .addCallback(
            dialog,
            new OnBackPressedCallback(true) {
              @Override
              public void handleOnBackPressed() {
                dismissAnimated();
              }
            });
    dialog.setOnDismissListener(
        d -> {
          cancelActiveRequest(false);
          persistConversation();
        });

    int screenH = a.getResources().getDisplayMetrics().heightPixels;
    if (scrimView != null) scrimView.setAlpha(0f);
    if (sheetRoot != null) sheetRoot.setTranslationY(screenH);
    if (emptyState != null) {
      emptyState.setAlpha(0f);
      emptyState.setTranslationY(Ui.dp(a, 18));
    }

    dialog.show();
    renderState();
    playEnterAnimation(screenH);
    return dialog;
  }

  private void playEnterAnimation(int fallbackHeight) {
    if (sheetRoot == null) return;
    sheetRoot.post(
        () -> {
          if (dismissing) return;
          float startY = sheetRoot.getHeight() > 0 ? sheetRoot.getHeight() : fallbackHeight;
          sheetRoot.setTranslationY(startY);
          if (scrimView != null) {
            scrimView.animate().cancel();
            scrimView.setAlpha(0f);
            scrimView
                .animate()
                .alpha(1f)
                .setDuration(260)
                .setInterpolator(EASE_SCRIM)
                .start();
          }
          sheetRoot.animate().cancel();
          sheetRoot
              .animate()
              .translationY(0f)
              .setDuration(350)
              .setInterpolator(EASE_OUT_SHEET)
              .start();
          if (emptyState != null && emptyState.getVisibility() == View.VISIBLE) {
            emptyState.animate().cancel();
            emptyState
                .animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(70)
                .setDuration(260)
                .setInterpolator(EASE_OUT_SHEET)
                .start();
          }
        });
  }

  void dismissAnimated() {
    if (dismissing) return;
    dismissing = true;
    hideKeyboard();
    cancelActiveRequest(false);
    persistConversation();
    if (dialog == null || !dialog.isShowing() || sheetRoot == null) {
      if (dialog != null && dialog.isShowing()) dialog.dismiss();
      return;
    }
    float targetY =
        sheetRoot.getHeight() > 0
            ? sheetRoot.getHeight() + Ui.dp(a, 24)
            : a.getResources().getDisplayMetrics().heightPixels;
    if (scrimView != null) {
      scrimView.animate().cancel();
      scrimView.animate().alpha(0f).setDuration(220).setInterpolator(EASE_SCRIM).start();
    }
    sheetRoot.animate().cancel();
    sheetRoot
        .animate()
        .translationY(targetY)
        .setDuration(240)
        .setInterpolator(EASE_IN_SHEET)
        .withEndAction(
            () -> {
              if (dialog != null && dialog.isShowing()) dialog.dismiss();
            })
        .start();
  }

  View buildRootView() {
    FrameLayout outer = new FrameLayout(a);
    outer.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));

    scrimView = new View(a);
    scrimView.setBackgroundColor(0x38000000);
    scrimView.setOnClickListener(v -> dismissAnimated());
    outer.addView(scrimView, new FrameLayout.LayoutParams(-1, -1));

    sheetRoot = Ui.column(a);
    sheetRoot.setBackground(backdropDrawable());
    sheetRoot.setClipToOutline(true);
    sheetRoot.setClickable(true);

    FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(-1, -1);
    sheetLp.topMargin = Ui.dp(a, 12);
    outer.addView(sheetRoot, sheetLp);

    ViewCompat.setOnApplyWindowInsetsListener(
        outer,
        (view, insets) -> {
          var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
          var ime = insets.getInsets(WindowInsetsCompat.Type.ime());
          FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) sheetRoot.getLayoutParams();
          lp.topMargin = bars.top + Ui.dp(a, 10);
          sheetRoot.setLayoutParams(lp);
          sheetRoot.setPadding(bars.left, 0, bars.right, Math.max(bars.bottom, ime.bottom));
          return insets;
        });

    View topBar = buildTopBar();
    attachSwipeDismiss(topBar);
    sheetRoot.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

    FrameLayout stage = new FrameLayout(a);
    messagesBox = Ui.column(a);
    messagesBox.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 16));
    messageScroll = Ui.scroll(a, messagesBox);
    stage.addView(messageScroll, new FrameLayout.LayoutParams(-1, -1));

    emptyState = buildEmptyState();
    attachSwipeDismiss(emptyState);
    stage.addView(emptyState, new FrameLayout.LayoutParams(-1, -1));

    sheetRoot.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
    sheetRoot.addView(buildComposer(), new LinearLayout.LayoutParams(-1, -2));

    renderState();
    return outer;
  }

  private void attachSwipeDismiss(View dragSurface) {
    final float touchSlop = ViewConfiguration.get(a).getScaledTouchSlop();
    final float dismissDist = Ui.dp(a, 110);
    final float[] startRawY = {0f};
    final long[] startTime = {0L};
    final boolean[] dragging = {false};
    dragSurface.setOnTouchListener(
        (v, event) -> {
          if (dismissing || sheetRoot == null) return false;
          switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
              startRawY[0] = event.getRawY();
              startTime[0] = event.getEventTime();
              dragging[0] = false;
              return true;
            }
            case MotionEvent.ACTION_MOVE -> {
              float dy = event.getRawY() - startRawY[0];
              if (!dragging[0] && dy > touchSlop) {
                dragging[0] = true;
                hideKeyboard();
              }
              if (dragging[0]) {
                float clamped = Math.max(0f, dy);
                sheetRoot.setTranslationY(clamped);
                if (scrimView != null && sheetRoot.getHeight() > 0) {
                  float progress = Math.min(1f, clamped / sheetRoot.getHeight());
                  scrimView.setAlpha(1f - progress);
                }
                return true;
              }
              return false;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
              if (!dragging[0]) return false;
              float dy = Math.max(0f, event.getRawY() - startRawY[0]);
              long dt = Math.max(1L, event.getEventTime() - startTime[0]);
              float velocity = (dy / dt) * 1000f;
              dragging[0] = false;
              if (dy > dismissDist || velocity > Ui.dp(a, 700)) {
                dismissAnimated();
              } else {
                sheetRoot
                    .animate()
                    .translationY(0f)
                    .setDuration(240)
                    .setInterpolator(EASE_OUT_SHEET)
                    .start();
                if (scrimView != null) {
                  scrimView
                      .animate()
                      .alpha(1f)
                      .setDuration(200)
                      .setInterpolator(EASE_SCRIM)
                      .start();
                }
              }
              return true;
            }
            default -> {
              return false;
            }
          }
        });
  }

  private GradientDrawable backdropDrawable() {
    boolean dark = Ui.isDark(a);
    int[] colors =
        dark
            ? new int[] {0xFF101829, 0xFF0C121D, 0xFF0E171E}
            : new int[] {0xFFEFF3FC, 0xFFF5F7FB, 0xFFEEF4F7};
    GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
    float r = Ui.dp(a, 28);
    d.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
    return d;
  }

  private GradientDrawable glassDrawable(float radiusDp) {
    boolean dark = Ui.isDark(a);
    int fill = dark ? 0xD91A2333 : 0xEBFFFFFF;
    int stroke = dark ? 0xFF2B374C : 0xFFDDE4F0;
    return Ui.roundedBg(a, fill, radiusDp, 1, stroke);
  }

  private View buildTopBar() {
    LinearLayout bar = Ui.row(a);
    bar.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 8));

    FrameLayout closeBtn = new FrameLayout(a);
    closeBtn.setBackground(glassDrawable(999));
    closeBtn.setElevation(Ui.dp(a, 2));
    ImageView closeIcon = new ImageView(a);
    closeIcon.setImageResource(R.drawable.ic_close);
    closeIcon.setImageTintList(ColorStateList.valueOf(Ui.primary(a)));
    closeBtn.addView(
        closeIcon, new FrameLayout.LayoutParams(Ui.dp(a, 19), Ui.dp(a, 19), Gravity.CENTER));
    closeBtn.setContentDescription("关闭助手");
    closeBtn.setClickable(true);
    closeBtn.setFocusable(true);
    closeBtn.setOnClickListener(v -> dismissAnimated());
    bar.addView(closeBtn, new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44)));

    bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));

    LinearLayout rightCapsule = Ui.row(a);
    rightCapsule.setBackground(glassDrawable(999));
    rightCapsule.setElevation(Ui.dp(a, 2));
    rightCapsule.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);

    FrameLayout newChatBtn = new FrameLayout(a);
    ImageView newChatIcon = new ImageView(a);
    newChatIcon.setImageResource(R.drawable.ic_new_chat);
    newChatIcon.setImageTintList(ColorStateList.valueOf(Ui.primary(a)));
    newChatBtn.addView(
        newChatIcon, new FrameLayout.LayoutParams(Ui.dp(a, 20), Ui.dp(a, 20), Gravity.CENTER));
    newChatBtn.setContentDescription("新对话");
    newChatBtn.setClickable(true);
    newChatBtn.setFocusable(true);
    newChatBtn.setOnClickListener(v -> resetConversation(true));
    rightCapsule.addView(newChatBtn, new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44)));

    FrameLayout histBtn = new FrameLayout(a);
    ImageView histIcon = new ImageView(a);
    histIcon.setImageResource(R.drawable.ic_history);
    histIcon.setImageTintList(ColorStateList.valueOf(Ui.primary(a)));
    histBtn.addView(
        histIcon, new FrameLayout.LayoutParams(Ui.dp(a, 21), Ui.dp(a, 21), Gravity.CENTER));
    histBtn.setContentDescription("历史记录");
    histBtn.setClickable(true);
    histBtn.setFocusable(true);
    histBtn.setOnClickListener(
        v -> {
          if (busy) return;
          hideKeyboard();
          persistConversation();
          showHistoryDialog();
        });
    historyBtn = histBtn;
    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44));
    hlp.leftMargin = Ui.dp(a, 4);
    rightCapsule.addView(histBtn, hlp);

    bar.addView(rightCapsule, new LinearLayout.LayoutParams(-2, Ui.dp(a, 44)));
    return bar;
  }

  private LinearLayout buildEmptyState() {
    LinearLayout center = Ui.column(a);
    center.setGravity(Gravity.CENTER);
    center.setPadding(Ui.dp(a, 24), 0, Ui.dp(a, 24), Ui.dp(a, 32));

    ImageView logo = new ImageView(a);
    logo.setImageResource(R.drawable.ic_book);
    logo.setImageTintList(
        ColorStateList.valueOf(Ui.isDark(a) ? 0xFFF8FAFC : 0xFF0F172A));
    logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
    logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    center.addView(logo, new LinearLayout.LayoutParams(Ui.dp(a, 82), Ui.dp(a, 82)));

    TextView prompt =
        Ui.text(a, "我们应该安排什么？", 21f, Ui.isDark(a) ? 0xFFF8FAFC : 0xFF0F172A);
    Ui.emphasize(prompt, 500);
    prompt.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, -2);
    plp.topMargin = Ui.dp(a, 18);
    center.addView(prompt, plp);
    return center;
  }

  private View buildComposer() {
    FrameLayout wrapper = new FrameLayout(a);
    wrapper.setPadding(Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 16), Ui.dp(a, 14));

    LinearLayout card = Ui.column(a);
    card.setBackground(glassDrawable(26));
    card.setElevation(Ui.dp(a, 3));
    card.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 10));

    attachmentBar = Ui.row(a);
    attachmentBar.setVisibility(View.GONE);
    attachmentBar.setPadding(0, 0, 0, Ui.dp(a, 8));
    card.addView(attachmentBar, new LinearLayout.LayoutParams(-1, -2));

    input = new EditText(a);
    input.setBackground(null);
    input.setHint("说说你的安排...");
    input.setHintTextColor(Ui.isDark(a) ? 0xFF64748B : 0xFF9EA7B3);
    input.setTextColor(Ui.ink(a));
    input.setTextSize(15.5f);
    input.setMinLines(1);
    input.setMaxLines(5);
    input.setGravity(Gravity.TOP | Gravity.START);
    input.setPadding(Ui.dp(a, 2), 0, Ui.dp(a, 4), Ui.dp(a, 6));
    input.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable s) {
            updateSendEnabled();
          }
        });
    card.addView(input, new LinearLayout.LayoutParams(-1, -2));

    LinearLayout actionRow = Ui.row(a);
    actionRow.setPadding(0, Ui.dp(a, 4), 0, 0);

    View photoBtn =
        composerAction(
            R.drawable.ic_photo,
            "截图",
            () -> {
              if (busy) return;
              hideKeyboard();
              a.assistantImagePicker.launch(new String[] {"image/*"});
            });
    actionRow.addView(photoBtn);

    View fileBtn =
        composerAction(
            R.drawable.ic_document,
            "文件",
            () -> {
              if (busy) return;
              hideKeyboard();
              a.assistantFilePicker.launch(
                  new String[] {
                    "application/pdf",
                    "text/plain",
                    "text/csv",
                    "application/json",
                    "image/*"
                  });
            });
    LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
    flp.leftMargin = Ui.dp(a, 14);
    actionRow.addView(fileBtn, flp);

    actionRow.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));

    sendBtn = new FrameLayout(a);
    sendBtn.setBackground(Ui.roundedBg(a, Ui.primary(a), 999, 0, 0));
    ImageView arrow = new ImageView(a);
    arrow.setImageResource(R.drawable.ic_arrow_up);
    arrow.setImageTintList(ColorStateList.valueOf(0xFFFFFFFF));
    sendBtn.addView(
        arrow, new FrameLayout.LayoutParams(Ui.dp(a, 18), Ui.dp(a, 18), Gravity.CENTER));
    sendBtn.setContentDescription("发送");
    sendBtn.setClickable(true);
    sendBtn.setFocusable(true);
    sendBtn.setOnClickListener(v -> sendCurrentInput());
    actionRow.addView(sendBtn, new LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)));

    card.addView(actionRow, new LinearLayout.LayoutParams(-1, -2));
    wrapper.addView(card, new FrameLayout.LayoutParams(-1, -2));
    return wrapper;
  }

  private View composerAction(int iconRes, String label, Runnable action) {
    LinearLayout row = Ui.row(a);
    row.setMinimumHeight(Ui.dp(a, 38));
    row.setPadding(Ui.dp(a, 4), Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6));
    row.addView(Ui.icon(a, iconRes, 18, Ui.primary(a)));
    TextView tv = Ui.text(a, label, 14.5f, Ui.primary(a));
    Ui.emphasize(tv, 500);
    tv.setIncludeFontPadding(false);
    tv.setPadding(Ui.dp(a, 6), 0, 0, 0);
    row.addView(tv);
    row.setClickable(true);
    row.setFocusable(true);
    row.setOnClickListener(v -> action.run());
    return row;
  }

  void onImagePicked(Uri uri) {
    if (uri == null) return;
    a.worker.execute(
        () -> {
          try {
            byte[] raw = readUriBytes(uri, 15 * 1024 * 1024);
            Bitmap decoded = decodeScaledBitmap(raw, 1600);
            if (decoded == null) throw new IOException("无法读取所选图片");
            ByteArrayOutputStream jpegOut = new ByteArrayOutputStream();
            decoded.compress(Bitmap.CompressFormat.JPEG, 85, jpegOut);
            String base64 = Base64.encodeToString(jpegOut.toByteArray(), Base64.NO_WRAP);
            String name = resolveDisplayName(uri, "截图");
            Bitmap thumb = decodeScaledBitmap(jpegOut.toByteArray(), 240);
            decoded.recycle();
            a.runOnUiThread(
                () -> {
                  if (a.isDestroyed()) return;
                  clearPendingAttachment();
                  pendingAttachment = new AssistantClient.Attachment(name, "image/jpeg", base64, null);
                  pendingThumbnail = thumb;
                  renderAttachmentBar();
                  updateSendEnabled();
                });
          } catch (Exception e) {
            a.runOnUiThread(() -> a.error(e));
          }
        });
  }

  void onFilePicked(Uri uri) {
    if (uri == null) return;
    String mime = a.getContentResolver().getType(uri);
    if (mime != null && mime.startsWith("image/")) {
      onImagePicked(uri);
      return;
    }
    a.worker.execute(
        () -> {
          try {
            String name = resolveDisplayName(uri, "附件");
            boolean isPdf =
                (mime != null && mime.contains("pdf"))
                    || name.toLowerCase(Locale.ROOT).endsWith(".pdf");
            String text;
            if (isPdf) {
              text = new PdfImporter().extractText(a, uri, 18000);
            } else {
              byte[] bytes = readUriBytes(uri, 5 * 1024 * 1024);
              text = new String(bytes, StandardCharsets.UTF_8).trim();
              if (text.length() > 18000) text = text.substring(0, 18000);
            }
            if (text.isEmpty()) throw new IOException("未能从文件中读取到文字内容");
            final String finalText = text;
            a.runOnUiThread(
                () -> {
                  if (a.isDestroyed()) return;
                  clearPendingAttachment();
                  pendingAttachment =
                      new AssistantClient.Attachment(
                          name, mime == null ? "text/plain" : mime, null, finalText);
                  renderAttachmentBar();
                  updateSendEnabled();
                });
          } catch (Exception e) {
            a.runOnUiThread(() -> a.error(e));
          }
        });
  }

  private void renderAttachmentBar() {
    if (attachmentBar == null) return;
    attachmentBar.removeAllViews();
    if (pendingAttachment == null) {
      attachmentBar.setVisibility(View.GONE);
      return;
    }
    attachmentBar.setVisibility(View.VISIBLE);
    LinearLayout chip = Ui.row(a);
    chip.setBackground(Ui.roundedBg(a, Ui.surfaceLow(a), 12, 1, Ui.outlineVariant(a)));
    chip.setPadding(Ui.dp(a, 10), Ui.dp(a, 6), Ui.dp(a, 10), Ui.dp(a, 6));

    if (pendingThumbnail != null) {
      ImageView img = new ImageView(a);
      img.setImageBitmap(pendingThumbnail);
      img.setScaleType(ImageView.ScaleType.CENTER_CROP);
      LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24));
      ilp.rightMargin = Ui.dp(a, 8);
      chip.addView(img, ilp);
    } else {
      ImageView ic = Ui.icon(a, R.drawable.ic_document, 16, Ui.primary(a));
      LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(a, 16), Ui.dp(a, 16));
      ilp.rightMargin = Ui.dp(a, 6);
      chip.addView(ic, ilp);
    }

    String label =
        pendingAttachment.base64Image() != null
            ? "已附截图 · " + pendingAttachment.name()
            : pendingAttachment.name();
    TextView nameTv = Ui.text(a, label, 12.5f, Ui.ink(a));
    nameTv.setSingleLine(true);
    nameTv.setEllipsize(TextUtils.TruncateAt.END);
    chip.addView(nameTv, new LinearLayout.LayoutParams(0, -2, 1));

    TextView remove = Ui.text(a, "移除", 12.5f, Ui.primary(a));
    Ui.emphasize(remove, 600);
    remove.setPadding(Ui.dp(a, 10), 0, 0, 0);
    remove.setClickable(true);
    remove.setFocusable(true);
    remove.setOnClickListener(
        v -> {
          clearPendingAttachment();
          renderAttachmentBar();
          updateSendEnabled();
        });
    chip.addView(remove);
    attachmentBar.addView(chip, new LinearLayout.LayoutParams(-1, -2));
  }

  private void clearPendingAttachment() {
    pendingAttachment = null;
    if (pendingThumbnail != null) {
      pendingThumbnail.recycle();
      pendingThumbnail = null;
    }
  }

  private void updateSendEnabled() {
    if (sendBtn == null || input == null) return;
    boolean hasText = !Ui.value(input).isEmpty();
    boolean canSend = !busy && (hasText || pendingAttachment != null);
    sendBtn.setEnabled(canSend);
    sendBtn.setClickable(canSend);
    sendBtn.setAlpha(canSend ? 1f : (Ui.isDark(a) ? 0.34f : 0.24f));
    if (historyBtn != null) {
      historyBtn.setEnabled(!busy);
      historyBtn.setAlpha(busy ? 0.35f : 1f);
    }
  }

  private void sendCurrentInput() {
    if (busy) return;
    String typed = Ui.value(input);
    AssistantClient.Attachment attachment = pendingAttachment;
    if (typed.isEmpty() && attachment == null) return;
    if (typed.length() > 6000) {
      a.toast("请求请保持在 6000 字以内");
      return;
    }

    final String key;
    try {
      key = new SecretStore(a).read();
      if (key.isEmpty()) {
        a.toast("请先配置 DeepSeek API Key");
        new SettingsScreen(a).api();
        return;
      }
    } catch (Exception e) {
      a.error(e);
      return;
    }

    String question =
        typed.isEmpty()
            ? (attachment.base64Image() != null
                ? "请识别这张截图中的课表或通知，并整理/调整我的课表。"
                : "请阅读这份附件中的课表或通知，并整理/调整我的课表。")
            : typed;
    String display =
        typed.isEmpty()
            ? (attachment.base64Image() != null
                ? "已发送截图"
                : "已发送文件：" + attachment.name())
            : typed;

    AssistantHistoryStore.Message userMsg = new AssistantHistoryStore.Message("user", display);
    if (attachment != null) {
      userMsg.attachmentLabel =
          attachment.base64Image() != null ? "截图 · " + attachment.name() : attachment.name();
    }
    conversation.messages.add(userMsg);
    if (conversation.messages.size() == 1) {
      conversation.title = AssistantHistoryStore.deriveTitle(conversation.messages);
    }

    hideKeyboard();
    input.setText("");
    clearPendingAttachment();
    renderAttachmentBar();

    Store.Snapshot base = a.store.snapshot();
    String term = a.settings.term().toString();
    List<AssistantClient.Turn> historyCopy = new ArrayList<>(conversation.modelHistory);

    busy = true;
    String requestId = UUID.randomUUID().toString();
    activeRequestId = requestId;
    renderState();
    scrollToBottom();

    a.worker.execute(
        () -> {
          try {
            Plan plan =
                new AssistantClient()
                    .propose(question, attachment, base, a.settings, key, historyCopy);
            if (!requestId.equals(activeRequestId)) return;
            List<Item> next = plan.preview(base.items(), LocalDate.parse(term));
            List<String> summaryLines = plan.summarize(base.items(), next);
            List<String> conflicts = Schedule.conflicts(next, LocalDate.parse(term));
            boolean changed = !summaryLines.isEmpty();
            if (changed) {
              historyStore.recordRevision(display, base.items());
              a.store.replace(base.revision(), next);
              writeLocalScheduleJson(next);
            }
            a.runOnUiThread(
                () -> {
                  if (a.isDestroyed() || !requestId.equals(activeRequestId)) return;
                  busy = false;
                  activeRequestId = "";
                  if (changed) a.refresh();

                  AssistantHistoryStore.Message replyMsg =
                      new AssistantHistoryStore.Message("assistant", plan.message);
                  replyMsg.summaryLines = new ArrayList<>(summaryLines);
                  replyMsg.conflicts = new ArrayList<>(conflicts);
                  conversation.messages.add(replyMsg);
                  conversation.modelHistory.add(new AssistantClient.Turn("user", question));
                  conversation.modelHistory.add(
                      new AssistantClient.Turn("assistant", Store.JSON.toJson(plan)));
                  if (changed) {
                    lastUndoSnapshot = base.items();
                    lastUndoMessageIndex = conversation.messages.size() - 1;
                  }
                  persistConversation();
                  if (dialog != null && dialog.isShowing()) {
                    renderState();
                    scrollToBottom();
                  }
                });
          } catch (Exception e) {
            a.runOnUiThread(
                () -> {
                  if (a.isDestroyed() || !requestId.equals(activeRequestId)) return;
                  busy = false;
                  activeRequestId = "";
                  if (!conversation.messages.isEmpty()
                      && "user".equals(
                          conversation.messages.get(conversation.messages.size() - 1).role)) {
                    conversation.messages.remove(conversation.messages.size() - 1);
                  }
                  if (input != null && !typed.isEmpty()) input.setText(typed);
                  renderState();
                  a.error(e);
                });
          }
        });
  }

  private void cancelActiveRequest(boolean restoreDraft) {
    if (!busy) return;
    activeRequestId = "";
    busy = false;
    if (!conversation.messages.isEmpty()
        && "user".equals(conversation.messages.get(conversation.messages.size() - 1).role)) {
      AssistantHistoryStore.Message removed =
          conversation.messages.remove(conversation.messages.size() - 1);
      if (restoreDraft && input != null && Ui.value(input).isEmpty()) {
        input.setText(removed.content);
        input.setSelection(removed.content.length());
      }
    }
    renderState();
  }

  private void resetConversation(boolean focusInput) {
    cancelActiveRequest(false);
    persistConversation();
    conversation = new AssistantHistoryStore.Conversation();
    lastUndoSnapshot = null;
    lastUndoMessageIndex = -1;
    clearPendingAttachment();
    if (input != null) input.setText("");
    renderAttachmentBar();
    renderState();
    if (focusInput && input != null) {
      input.requestFocus();
      InputMethodManager imm =
          (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
      if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }
  }

  private void openConversation(AssistantHistoryStore.Conversation target) {
    cancelActiveRequest(false);
    persistConversation();
    conversation = target;
    lastUndoSnapshot = null;
    lastUndoMessageIndex = -1;
    clearPendingAttachment();
    if (input != null) input.setText("");
    renderAttachmentBar();
    renderState();
    scrollToBottom();
  }

  private void persistConversation() {
    if (conversation != null && !conversation.messages.isEmpty()) {
      historyStore.saveConversation(conversation);
    }
  }

  private void renderState() {
    if (messagesBox == null || emptyState == null) return;
    messagesBox.removeAllViews();
    boolean empty = conversation.messages.isEmpty() && !busy;
    emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
    messageScroll.setVisibility(empty ? View.INVISIBLE : View.VISIBLE);

    for (int i = 0; i < conversation.messages.size(); i++) {
      messagesBox.addView(buildMessageView(conversation.messages.get(i), i));
    }

    if (busy) {
      LinearLayout busyRow = Ui.row(a);
      busyRow.setPadding(Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6), Ui.dp(a, 8));
      ProgressBar pb = new ProgressBar(a, null, android.R.attr.progressBarStyleSmall);
      busyRow.addView(pb);
      TextView label = Ui.text(a, "正在整理…", 14f, Ui.muted(a));
      label.setPadding(Ui.dp(a, 10), 0, 0, 0);
      busyRow.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
      TextView cancel = Ui.text(a, "取消", 14f, Ui.primary(a));
      Ui.emphasize(cancel, 600);
      cancel.setPadding(Ui.dp(a, 10), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4));
      cancel.setClickable(true);
      cancel.setFocusable(true);
      cancel.setOnClickListener(v -> cancelActiveRequest(true));
      busyRow.addView(cancel);
      messagesBox.addView(busyRow, Ui.wrap(a, 4, 8));
    }

    updateSendEnabled();
  }

  private View buildMessageView(AssistantHistoryStore.Message msg, int index) {
    boolean isUser = "user".equals(msg.role);
    boolean dark = Ui.isDark(a);

    LinearLayout row = Ui.column(a);
    row.setGravity(isUser ? Gravity.END : Gravity.START);
    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
    rowLp.bottomMargin = Ui.dp(a, 12);
    row.setLayoutParams(rowLp);

    LinearLayout bubble = Ui.column(a);
    int bg =
        isUser
            ? (dark ? 0x2E5B8DEF : 0x1A2B5CE6)
            : (dark ? 0xFF171F2E : 0xF7FFFFFF);
    int stroke = isUser ? 0 : Ui.outlineVariant(a);
    bubble.setBackground(Ui.roundedBg(a, bg, 18, isUser ? 0 : 1, stroke));
    bubble.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));

    if (msg.attachmentLabel != null && !msg.attachmentLabel.isEmpty()) {
      TextView att = Ui.text(a, msg.attachmentLabel, 12f, Ui.primary(a));
      Ui.emphasize(att, 600);
      att.setPadding(0, 0, 0, Ui.dp(a, 4));
      bubble.addView(att);
    }

    TextView body = Ui.text(a, msg.content, 14.5f, Ui.ink(a));
    body.setLineSpacing(Ui.dp(a, 2.5f), 1f);
    body.setTextIsSelectable(true);
    bubble.addView(body);

    if (!isUser && msg.summaryLines != null && !msg.summaryLines.isEmpty()) {
      View sep = new View(a);
      sep.setBackgroundColor(Ui.outlineVariant(a));
      LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 1);
      slp.topMargin = Ui.dp(a, 10);
      slp.bottomMargin = Ui.dp(a, 8);
      bubble.addView(sep, slp);

      for (String line : msg.summaryLines) {
        TextView opRow = Ui.text(a, "• " + line, 13f, Ui.ink(a));
        opRow.setPadding(0, Ui.dp(a, 2), 0, Ui.dp(a, 2));
        bubble.addView(opRow);
      }

      if (msg.conflicts != null && !msg.conflicts.isEmpty()) {
        TextView conflictView =
            Ui.text(
                a,
                "时间冲突：\n" + String.join("\n", msg.conflicts),
                12.5f,
                dark ? 0xFFF87171 : 0xFFDC2626);
        conflictView.setPadding(0, Ui.dp(a, 6), 0, 0);
        bubble.addView(conflictView);
      }

      if (index == lastUndoMessageIndex && lastUndoSnapshot != null) {
        TextView undoBtn = Ui.pillBadge(a, "撤销本次修改", Ui.surfaceLow(a), Ui.ink(a));
        undoBtn.setTextSize(12.5f);
        undoBtn.setBackground(Ui.roundedBg(a, Ui.surfaceLow(a), 999, 1, Ui.outlineVariant(a)));
        undoBtn.setPadding(Ui.dp(a, 14), Ui.dp(a, 7), Ui.dp(a, 14), Ui.dp(a, 7));
        undoBtn.setClickable(true);
        undoBtn.setFocusable(true);
        undoBtn.setOnClickListener(
            v -> {
              try {
                Store.Snapshot current = a.store.snapshot();
                a.store.replace(current.revision(), lastUndoSnapshot);
                writeLocalScheduleJson(lastUndoSnapshot);
                lastUndoSnapshot = null;
                lastUndoMessageIndex = -1;
                a.refresh();
                renderState();
                a.toast("已撤销本次修改");
              } catch (Exception ex) {
                a.error(ex);
              }
            });
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-2, -2);
        ulp.topMargin = Ui.dp(a, 10);
        bubble.addView(undoBtn, ulp);
      }
    }

    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
    if (isUser) {
      blp.leftMargin = Ui.dp(a, 44);
    } else {
      blp.rightMargin = Ui.dp(a, 24);
    }
    row.addView(bubble, blp);
    return row;
  }

  private void showHistoryDialog() {
    AssistantHistoryStore.Archive archive = historyStore.load();
    LinearLayout box = Ui.column(a);
    box.setPadding(Ui.dp(a, 18), Ui.dp(a, 8), Ui.dp(a, 18), Ui.dp(a, 16));

    final Dialog[] historyDialog = new Dialog[1];

    TextView convHeader = Ui.sectionHeader(a, "对话");
    convHeader.setPadding(Ui.dp(a, 6), Ui.dp(a, 8), 0, Ui.dp(a, 6));
    box.addView(convHeader);
    if (archive.conversations.isEmpty()) {
      TextView empty = Ui.text(a, "暂无历史对话", 13.5f, Ui.muted(a));
      empty.setPadding(Ui.dp(a, 6), Ui.dp(a, 4), 0, Ui.dp(a, 8));
      box.addView(empty);
    } else {
      int total = archive.conversations.size();
      for (int i = 0; i < total; i++) {
        AssistantHistoryStore.Conversation c = archive.conversations.get(i);
        String time = formatTime(c.updatedAt);
        var card =
            Ui.listItem(
                a,
                0,
                c.title == null || c.title.isEmpty() ? "新对话" : c.title,
                time,
                Ui.icon(a, R.drawable.ic_chevron_right, 18, Ui.muted(a)),
                i,
                total,
                () -> {
                  openConversation(c);
                  if (historyDialog[0] != null) historyDialog[0].dismiss();
                });
        card.setOnLongClickListener(
            v -> {
              new MaterialAlertDialogBuilder(a)
                  .setTitle("删除对话？")
                  .setNegativeButton("取消", null)
                  .setPositiveButton(
                      "删除",
                      (d, w) -> {
                        historyStore.deleteConversation(c.id);
                        if (historyDialog[0] != null) historyDialog[0].dismiss();
                        showHistoryDialog();
                      })
                  .show();
              return true;
            });
        box.addView(card);
      }
    }

    TextView revHeader = Ui.sectionHeader(a, "课表恢复记录");
    revHeader.setPadding(Ui.dp(a, 6), Ui.dp(a, 14), 0, Ui.dp(a, 6));
    box.addView(revHeader);
    if (archive.revisions.isEmpty()) {
      TextView empty = Ui.text(a, "暂无恢复记录", 13.5f, Ui.muted(a));
      empty.setPadding(Ui.dp(a, 6), Ui.dp(a, 4), 0, Ui.dp(a, 8));
      box.addView(empty);
    } else {
      int total = archive.revisions.size();
      for (int i = 0; i < total; i++) {
        AssistantHistoryStore.Revision rev = archive.revisions.get(i);
        String sub = formatTime(rev.createdAt) + " · " + rev.items.size() + " 项安排";
        box.addView(
            Ui.listItem(
                a,
                0,
                rev.title + " · 更改前",
                sub,
                Ui.icon(a, R.drawable.ic_restore, 18, Ui.primary(a)),
                i,
                total,
                () ->
                    new MaterialAlertDialogBuilder(a)
                        .setTitle("恢复课表？")
                        .setMessage("恢复到此操作前的 " + rev.items.size() + " 项安排。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton(
                            "恢复",
                            (d, w) -> {
                              try {
                                Store.Snapshot current = a.store.snapshot();
                                historyStore.recordRevision("恢复前备份", current.items());
                                a.store.replace(current.revision(), rev.items);
                                writeLocalScheduleJson(rev.items);
                                a.refresh();
                                if (historyDialog[0] != null) historyDialog[0].dismiss();
                                a.toast("已恢复课表");
                              } catch (Exception ex) {
                                a.error(ex);
                              }
                            })
                        .show()));
      }
    }

    historyDialog[0] =
        new MaterialAlertDialogBuilder(a)
            .setTitle("历史记录")
            .setView(Ui.scroll(a, box))
            .setNeutralButton(
                "新对话",
                (d, w) -> resetConversation(true))
            .setPositiveButton("完成", null)
            .show();
  }

  private String formatTime(long epochMillis) {
    return Instant.ofEpochMilli(epochMillis)
        .atZone(a.settings.zone())
        .format(HISTORY_FMT);
  }

  private void scrollToBottom() {
    if (messageScroll != null) {
      messageScroll.post(() -> messageScroll.fullScroll(View.FOCUS_DOWN));
    }
  }

  private void hideKeyboard() {
    if (input == null) return;
    input.clearFocus();
    InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
    if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
  }

  private byte[] readUriBytes(Uri uri, int maxBytes) throws IOException {
    try (InputStream in = a.getContentResolver().openInputStream(uri);
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      if (in == null) throw new IOException("无法打开所选文件");
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) != -1) {
        if (out.size() + n > maxBytes) throw new IOException("文件过大，请精简后重试");
        out.write(buf, 0, n);
      }
      return out.toByteArray();
    }
  }

  private Bitmap decodeScaledBitmap(byte[] raw, int maxSide) {
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
    int sample = 1;
    int longest = Math.max(bounds.outWidth, bounds.outHeight);
    while (longest / sample > maxSide * 2) sample *= 2;
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inSampleSize = sample;
    Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
    if (bmp == null) return null;
    int max = Math.max(bmp.getWidth(), bmp.getHeight());
    if (max <= maxSide) return bmp;
    float scale = (float) maxSide / max;
    Bitmap scaled =
        Bitmap.createScaledBitmap(
            bmp,
            Math.max(1, Math.round(bmp.getWidth() * scale)),
            Math.max(1, Math.round(bmp.getHeight() * scale)),
            true);
    if (scaled != bmp) bmp.recycle();
    return scaled;
  }

  private String resolveDisplayName(Uri uri, String fallback) {
    try (Cursor cursor =
        a.getContentResolver()
            .query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) {
        String name = cursor.getString(0);
        if (name != null && !name.trim().isEmpty()) return name.trim();
      }
    } catch (Exception ignored) {
    }
    return fallback;
  }

  private void writeLocalScheduleJson(List<Item> items) {
    try {
      String json = Backup.export(new Store.Snapshot(0, items), a.settings);
      File file = new File(a.getFilesDir(), "yiclass-schedule.json");
      try (FileOutputStream out = new FileOutputStream(file)) {
        out.write(json.getBytes(StandardCharsets.UTF_8));
      }
    } catch (Exception ignored) {
    }
  }
}

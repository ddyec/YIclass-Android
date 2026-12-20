package com.ddyec.yiclass.core;

import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

public final class Weeks {
  public static final int MAX_INPUT_LENGTH = 128;
  public static final int MAX_TOKENS = 32;
  static final int MAX_CACHE_SIZE = 512;

  private static final Pattern WHITESPACE = Pattern.compile("\\s+");
  private static final Pattern SEGMENT =
      Pattern.compile("(\\d{1,2})(?:-(\\d{1,2}))?(?:\\(([单双])\\))?");
  private static final ConcurrentHashMap<String, Integer> MASK_CACHE = new ConcurrentHashMap<>();

  private Weeks() {}

  static int cacheSize() {
    return MASK_CACHE.size();
  }

  private static boolean isFastNormalized(String input) {
    for (int i = 0, n = input.length(); i < n; i++) {
      char c = input.charAt(i);
      if (c == '~' || Character.isWhitespace(c)) return false;
      if (c >= 128 && c != '单' && c != '双') return false;
    }
    return true;
  }

  private static String normalize(String input) {
    String normalized = Normalizer.normalize(input, Normalizer.Form.NFKC);
    return WHITESPACE
        .matcher(normalized)
        .replaceAll("")
        .replace("第", "")
        .replace("周", "")
        .replace("、", ",")
        .replace("，", ",")
        .replace("–", "-")
        .replace("~", "-");
  }

  private static int parseTwoDigits(String s, int start, int end) {
    int first = s.charAt(start) - '0';
    return end - start == 1 ? first : first * 10 + (s.charAt(start + 1) - '0');
  }

  public static int parseMask(String input) {
    if (input == null || input.isEmpty()) throw new IllegalArgumentException("周次不能为空");
    if (input.length() > MAX_INPUT_LENGTH)
      throw new IllegalArgumentException("周次描述过长（最多" + MAX_INPUT_LENGTH + "字）");
    Integer cached = MASK_CACHE.get(input);
    if (cached != null) return cached;
    int mask = computeMask(input);
    if (MASK_CACHE.size() >= MAX_CACHE_SIZE) {
      MASK_CACHE.clear();
    }
    MASK_CACHE.put(input, mask);
    return mask;
  }

  private static int computeMask(String input) {
    String s = isFastNormalized(input) ? input : normalize(input);
    int mask = 0;
    Matcher m = SEGMENT.matcher(s);
    int start = 0;
    int len = s.length();
    int tokens = 0;
    while (true) {
      if (++tokens > MAX_TOKENS)
        throw new IllegalArgumentException("周次分段过多（最多" + MAX_TOKENS + "段）");
      int comma = s.indexOf(',', start);
      int end = comma < 0 ? len : comma;
      m.region(start, end);
      if (!m.matches()) throw new IllegalArgumentException("周次格式示例：1-16、1-15(单)、2,4,6");
      int a = parseTwoDigits(s, m.start(1), m.end(1));
      int b = m.start(2) < 0 ? a : parseTwoDigits(s, m.start(2), m.end(2));
      if (a < 1 || b > 30 || a > b) throw new IllegalArgumentException("周次必须在1–30周内");
      int parityStart = m.start(3);
      if (parityStart < 0) {
        for (int i = a; i <= b; i++) mask |= 1 << i;
      } else {
        boolean odd = s.charAt(parityStart) == '单';
        for (int i = a; i <= b; i++) {
          if ((i & 1) == (odd ? 1 : 0)) mask |= 1 << i;
        }
      }
      if (comma < 0) break;
      start = comma + 1;
    }
    if (mask == 0) throw new IllegalArgumentException("周次不能为空");
    return mask;
  }

  public static boolean contains(String input, int week) {
    if (week < 1 || week > 30) return false;
    return (parseMask(input) & (1 << week)) != 0;
  }

  public static Set<Integer> parse(String input) {
    int mask = parseMask(input);
    Set<Integer> result = new TreeSet<>();
    for (int i = 1; i <= 30; i++) {
      if ((mask & (1 << i)) != 0) result.add(i);
    }
    return result;
  }

  public static String canonical(String input) {
    return parse(input).toString();
  }
}

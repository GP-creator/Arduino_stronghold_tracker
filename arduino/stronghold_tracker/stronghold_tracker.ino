/*
 * Stronghold Tracker — Arduino Uno R3
 *
 * Receives the Fabric mod's 5 Hz serial stream and drives an LCD1602 + two LEDs.
 *
 * Wire protocol (one line, newline-terminated, 9600 8N1):
 *     S,<state>,<target_x>,<target_z>,<player_x>,<player_z>,<player_yaw>\n
 *   state  : IDLE | ONE | LOCKED | ERROR
 *   coords : signed integers (target is 0 unless LOCKED)
 *   yaw    : float, one decimal, Minecraft convention (0=south, 90=west, 180=north, 270=east)
 *
 * Hardware (do not change pins):
 *   LCD1602 (4-bit): RS=12, E=11, D4=5, D5=4, D6=3, D7=2
 *   Green LED = D8, Red LED = D9
 *
 * No blocking: nothing uses delay() over ~10 ms; all timing via millis().
 */

#include <LiquidCrystal.h>

// LiquidCrystal(rs, enable, d4, d5, d6, d7) — Arduino pins wired to the LCD.
LiquidCrystal lcd(12, 11, 5, 4, 3, 2);

const int PIN_LED_GREEN = 8;
const int PIN_LED_RED   = 9;

// ---- Custom arrow glyphs (5x8). Indices double as the octant -> direction map. ----
enum Arrow { AR_N = 0, AR_NE, AR_E, AR_SE, AR_S, AR_SW, AR_W, AR_NW };

byte GLYPH_N[8]  = { 0b00100, 0b01110, 0b10101, 0b00100, 0b00100, 0b00100, 0b00100, 0b00000 };
byte GLYPH_NE[8] = { 0b01111, 0b00011, 0b00101, 0b01001, 0b10000, 0b00000, 0b00000, 0b00000 };
byte GLYPH_E[8]  = { 0b00000, 0b00100, 0b00010, 0b11111, 0b00010, 0b00100, 0b00000, 0b00000 };
byte GLYPH_SE[8] = { 0b00000, 0b00000, 0b00000, 0b10000, 0b01001, 0b00101, 0b00011, 0b01111 };
byte GLYPH_S[8]  = { 0b00100, 0b00100, 0b00100, 0b00100, 0b10101, 0b01110, 0b00100, 0b00000 };
byte GLYPH_SW[8] = { 0b00000, 0b00000, 0b00000, 0b00001, 0b10010, 0b10100, 0b11000, 0b11110 };
byte GLYPH_W[8]  = { 0b00000, 0b00100, 0b01000, 0b11111, 0b01000, 0b00100, 0b00000, 0b00000 };
byte GLYPH_NW[8] = { 0b11110, 0b11000, 0b10100, 0b10010, 0b00001, 0b00000, 0b00000, 0b00000 };

// ---- Parsed state from the mod ----
enum TrackState { ST_IDLE, ST_ONE, ST_LOCKED, ST_ERROR };

struct TrackData {
  TrackState state;
  long tx, tz, px, pz;
  float yaw;
};

TrackData cur = { ST_IDLE, 0, 0, 0, 0, 0.0f };

// ---- Serial line buffer ----
const byte BUF_MAX = 63;
char buf[BUF_MAX + 1];
byte bufLen = 0;

// ---- LED distance ring buffer (3 samples, one per second) ----
const float LED_EPS = 0.5f;     // distances within this are treated as "equal"
float distSamples[3] = { 0, 0, 0 };
byte  distCount = 0;
unsigned long lastSampleMs = 0;

void setup() {
  Serial.begin(9600);

  pinMode(PIN_LED_GREEN, OUTPUT);
  pinMode(PIN_LED_RED, OUTPUT);
  setLeds(false, false);

  lcd.createChar(AR_N,  GLYPH_N);
  lcd.createChar(AR_NE, GLYPH_NE);
  lcd.createChar(AR_E,  GLYPH_E);
  lcd.createChar(AR_SE, GLYPH_SE);
  lcd.createChar(AR_S,  GLYPH_S);
  lcd.createChar(AR_SW, GLYPH_SW);
  lcd.createChar(AR_W,  GLYPH_W);
  lcd.createChar(AR_NW, GLYPH_NW);

  lcd.begin(16, 2);
  lcd.clear();
}

void loop() {
  readSerial();    // parse any complete lines into `cur`
  updateDisplay(); // redraw LCD only when something changed
  updateLeds();    // sample distance once/sec while LOCKED, drive LEDs
}

// ---------------------------------------------------------------------------

void readSerial() {
  while (Serial.available() > 0) {
    char c = Serial.read();
    if (c == '\n') {
      buf[bufLen] = '\0';
      parseLine(buf);
      bufLen = 0;
    } else if (c == '\r') {
      // ignore CR
    } else if (bufLen < BUF_MAX) {
      buf[bufLen++] = c;
    } else {
      // Overflow: drop the partial line; the next '\n' resynchronizes us.
      bufLen = 0;
    }
  }
}

// Parse one line. Malformed lines are dropped (cur is left unchanged).
void parseLine(char *s) {
  if (s[0] != 'S' || s[1] != ',') {
    return; // not our line / lost sync
  }

  char *tag    = strtok(s, ",");
  char *stTok  = strtok(NULL, ",");
  char *txTok  = strtok(NULL, ",");
  char *tzTok  = strtok(NULL, ",");
  char *pxTok  = strtok(NULL, ",");
  char *pzTok  = strtok(NULL, ",");
  char *yawTok = strtok(NULL, ",");

  if (tag == NULL || stTok == NULL || txTok == NULL || tzTok == NULL ||
      pxTok == NULL || pzTok == NULL || yawTok == NULL) {
    return; // too few fields
  }
  if (strtok(NULL, ",") != NULL) {
    return; // too many fields
  }

  TrackState st;
  if      (strcmp(stTok, "IDLE")   == 0) st = ST_IDLE;
  else if (strcmp(stTok, "ONE")    == 0) st = ST_ONE;
  else if (strcmp(stTok, "LOCKED") == 0) st = ST_LOCKED;
  else if (strcmp(stTok, "ERROR")  == 0) st = ST_ERROR;
  else return; // unknown state

  cur.state = st;
  cur.tx = atol(txTok);
  cur.tz = atol(tzTok);
  cur.px = atol(pxTok);
  cur.pz = atol(pzTok);
  cur.yaw = atof(yawTok);
}

// ---------------------------------------------------------------------------

// Bearing to the target in Minecraft's yaw convention, normalized to [0, 360).
float targetBearing() {
  float dx = (float)(cur.tx - cur.px);
  float dz = (float)(cur.tz - cur.pz);
  float deg = atan2(-dx, dz) * 180.0f / PI;
  deg = fmod(deg + 360.0f, 360.0f);
  return deg;
}

// 0..7 octant -> Arrow index (N, NE, E, SE, S, SW, W, NW).
int arrowForLocked() {
  float rel = targetBearing() - cur.yaw;
  while (rel > 180.0f)  rel -= 360.0f;
  while (rel < -180.0f) rel += 360.0f;
  int idx = (int)lround(rel / 45.0f);
  idx = ((idx % 8) + 8) % 8;
  return idx;
}

long targetDistance() {
  float dx = (float)(cur.tx - cur.px);
  float dz = (float)(cur.tz - cur.pz);
  return lround(sqrt(dx * dx + dz * dz));
}

// ---------------------------------------------------------------------------

void updateDisplay() {
  // Only redraw when the visible content changes, to avoid flicker.
  static TrackState shownState = (TrackState)255;
  static int  shownArrow = -1;
  static long shownDist  = -1;

  if (cur.state == ST_LOCKED) {
    int arrow = arrowForLocked();
    long dist = targetDistance();
    if (shownState == ST_LOCKED && arrow == shownArrow && dist == shownDist) {
      return; // nothing changed
    }
    shownState = ST_LOCKED;
    shownArrow = arrow;
    shownDist  = dist;

    printPadded(0, "Stronghold");

    // Line 2: "<arrow> <dist>m"  (arrow is a custom glyph, printed separately)
    char num[12];
    ltoa(dist, num, 10);
    lcd.setCursor(0, 1);
    lcd.write((uint8_t)arrow);
    lcd.print(' ');
    lcd.print(num);
    lcd.print('m');
    padTo(3 + (int)strlen(num), 16); // arrow(1) + space(1) + digits + 'm'(1)
    return;
  }

  if (cur.state == shownState) {
    return; // non-LOCKED states are static; nothing to redraw
  }
  shownState = cur.state;
  shownArrow = -1;
  shownDist  = -1;

  switch (cur.state) {
    case ST_IDLE:
      printPadded(0, "Stronghold Trkr");
      printPadded(1, "Throw eye 1/2");
      break;
    case ST_ONE:
      printPadded(0, "Stronghold Trkr");
      printPadded(1, "Throw eye 2/2");
      break;
    case ST_ERROR:
      printPadded(0, "Bad throws");
      printPadded(1, "Try again");
      break;
    default:
      break;
  }
}

// Print text at the start of `row` and clear the rest of the line.
void printPadded(int row, const char *text) {
  lcd.setCursor(0, row);
  lcd.print(text);
  padTo(strlen(text), 16);
}

// Fill columns [from, to) on the current line with spaces (cursor is already at `from`).
void padTo(int from, int to) {
  for (int i = from; i < to; i++) {
    lcd.print(' ');
  }
}

// ---------------------------------------------------------------------------

void updateLeds() {
  if (cur.state != ST_LOCKED) {
    distCount = 0;       // clear the buffer
    setLeds(false, false);
    return;
  }

  unsigned long now = millis();
  // First sample immediately on entering LOCKED (buffer empty), then once per second.
  if (distCount == 0 || (now - lastSampleMs) >= 1000) {
    lastSampleMs = now;

    float dx = (float)(cur.tx - cur.px);
    float dz = (float)(cur.tz - cur.pz);
    float dist = sqrt(dx * dx + dz * dz);

    // shift into a 3-deep ring: [0]=oldest, [2]=newest
    distSamples[0] = distSamples[1];
    distSamples[1] = distSamples[2];
    distSamples[2] = dist;
    if (distCount < 3) distCount++;

    if (distCount == 3) {
      float newest = distSamples[2];
      float oldest = distSamples[0];
      if (newest < oldest - LED_EPS)      setLeds(true,  false); // getting closer
      else if (newest > oldest + LED_EPS) setLeds(false, true);  // getting farther
      else                                setLeds(false, false); // unchanged
    } else {
      setLeds(false, false); // not enough samples yet
    }
  }
}

void setLeds(bool green, bool red) {
  digitalWrite(PIN_LED_GREEN, green ? HIGH : LOW);
  digitalWrite(PIN_LED_RED,   red   ? HIGH : LOW);
}

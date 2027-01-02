// Unit tests of the portable core (make firmware-test).
#include <cstdio>
#include <string>

#include <cmath>
#include <vector>

#include "dates.h"
#include "sounds.h"
#include "fake.h"

using namespace farouk;

static int failures = 0;
#define CHECK(cond)                                                       \
    do {                                                                  \
        if (!(cond)) {                                                    \
            std::fprintf(stderr, "%s:%d: CHECK(%s)\n", __FILE__, __LINE__, #cond); \
            failures++;                                                   \
        }                                                                 \
    } while (0)
#define CHECK_EQ(a, b)                                                    \
    do {                                                                  \
        auto va = (a);                                                    \
        auto vb = (b);                                                    \
        if (!(va == vb)) {                                                \
            std::fprintf(stderr, "%s:%d: %s != %s\n", __FILE__, __LINE__, #a, #b); \
            failures++;                                                   \
        }                                                                 \
    } while (0)

static void testDates() {
    // Same labels as web/src/lib/dates.ts.
    CHECK_EQ(dates::formatDue("2026-12-19", "2026-12-19"), std::string("Aujourd'hui"));
    CHECK_EQ(dates::formatDue("2026-12-20", "2026-12-19"), std::string("Demain"));
    CHECK_EQ(dates::formatDue("2026-12-18", "2026-12-19"), std::string("Hier"));
    CHECK_EQ(dates::formatDue("2026-12-22", "2026-12-19"), std::string("mar. 22 déc."));
    CHECK_EQ(dates::formatDue("2027-02-01", "2026-12-19"), std::string("lun. 1 févr."));
    CHECK_EQ(dates::longDate("2026-12-19"), std::string("Samedi 19 décembre"));
    CHECK_EQ(dates::dayHeading("2026-12-20", "2026-12-19"), std::string("Demain · Dimanche 20 décembre"));
    CHECK_EQ(dates::addDays("2026-12-31", 1), std::string("2027-01-01"));
    CHECK_EQ(dates::addDays("2028-03-01", -1), std::string("2028-02-29"));
    CHECK_EQ(dates::nextMonday("2026-12-19"), std::string("2026-12-21"));
    CHECK_EQ(dates::nextMonday("2026-12-21"), std::string("2026-12-28"));  // a Monday: the next one
    CHECK_EQ(dates::shortDayMonth("2026-12-19"), std::string("19 déc."));
    CHECK_EQ(draw::upper("Demain · éèà œ"), std::string("DEMAIN · ÉÈÀ Œ"));
}

static void testCanvas() {
    static uint8_t frame[Canvas::kBytes];
    Canvas c(frame, false);
    c.clear();
    c.pixel(0, 0, Color::Black);
    // Logical top-left lands at panel (0, 479): bottom-left of the landscape frame.
    CHECK_EQ(frame[479 * Canvas::kRowBytes], static_cast<uint8_t>(0x7F));
    CHECK(c.black(0, 0) && !c.black(1, 0));
    Canvas f(frame, true);
    f.clear();
    f.pixel(0, 0, Color::Black);
    // Flipped: panel (799, 0), last bit of the first row.
    CHECK_EQ(frame[Canvas::kRowBytes - 1], static_cast<uint8_t>(0xFE));
    CHECK_EQ(Canvas::ellipsize("Choisir les photos du pêle-mêle", fonts::r22, 120).substr(0, 4), std::string("Choi"));
    CHECK(Canvas::textWidth(Canvas::ellipsize("Choisir les photos du pêle-mêle", fonts::r22, 120), fonts::r22) <= 120);
    auto lines = Canvas::wrap("un deux trois quatre cinq six sept huit neuf dix", fonts::r22, 120, 2);
    CHECK_EQ(lines.size(), static_cast<size_t>(2));
    CHECK(fonts::r22.find(0x00E9) != nullptr);  // é
    CHECK(fonts::r16.find(0x2026) != nullptr);  // …
}

static void testModel() {
    TodayData d;
    CHECK(parseToday(R"({"date":"2026-12-19","timezone":"Europe/Paris","spaces":[{"id":"s1","name":"Perso"}],
        "projects":[{"id":"p1","name":"Maison","space_id":"s1","is_inbox":false}],
        "overdue":[{"id":"a","title":"Payer le loyer","due_date":"2026-12-17","priority":1,"project":"Maison"}],
        "today":[{"id":"b","title":"Vider la machine","due_date":"2026-12-19","due_time":"09:00","priority":4,
        "project":"Maison","recurring":true}],"upcoming":[]})", d));
    CHECK(d.valid);
    CHECK_EQ(d.todayCount(), 2);
    CHECK_EQ(d.today[0].dueTime, std::string("09:00"));
    CHECK(d.today[0].recurring);
    CHECK_EQ(d.projectName("p1"), std::string("Maison"));
    CHECK(!parseToday("not json", d));
    CHECK(d.valid);  // unchanged on error

    VoiceResult v;
    CHECK(parseVoice(R"({"status":"ok","provider":"fake","transcript":"Acheter du pain demain.","items":[
        {"draft":{"title":"Acheter du pain","due_date":"2026-12-20","due_time":"","priority":4,
        "project_id":"p1","labels":[],"subtasks":[]},"warnings":[]}]})", v));
    CHECK_EQ(v.drafts.size(), static_cast<size_t>(1));
    CHECK_EQ(v.drafts[0].projectId, std::string("p1"));
    std::string body = createBody(v.drafts, "Europe/Paris", v.transcript);
    CHECK(body.find(R"("tasks":[{"title":"Acheter du pain")") != std::string::npos);
    CHECK(body.find(R"("transcript":"Acheter du pain demain.")") != std::string::npos);
}

struct Rig {
    FakeServices fake;
    TodayData data = sampleData();
    Status status;
    Shell shell{fake, data, status};
    uint32_t now = 1000;
    void press(Key k, Press p = Press::Short) {
        shell.handle({k, p}, now += 100);
        shell.tick(now += 10);
    }
    void wait(uint32_t ms) { shell.tick(now += ms); }
    // Draws the current screen, as the platform does after a change.
    void render() {
        static uint8_t frame[Canvas::kBytes];
        Canvas c(frame, false);
        shell.render(c);
    }
};

static void testCompleteWithUndo() {
    Rig r;
    r.press(Key::Ok);  // open Tâches
    r.press(Key::Ok);  // complete « Passer la serpillière »
    CHECK(r.shell.bannerActive());
    CHECK(r.shell.hidden("t1"));
    CHECK(r.fake.calls.empty());
    r.press(Key::Back);  // undo
    CHECK(!r.shell.bannerActive());
    CHECK(!r.shell.hidden("t1"));
    r.wait(6000);
    CHECK(r.fake.calls.empty());

    r.press(Key::Ok);  // complete again, let it run
    r.wait(5100);
    CHECK_EQ(r.fake.calls.size(), static_cast<size_t>(1));
    CHECK_EQ(r.fake.calls[0], std::string("complete t1"));
    CHECK_EQ(r.data.overdue.size(), static_cast<size_t>(2));
}

static void testPostponeFromActions() {
    Rig r;
    r.press(Key::Ok);
    r.press(Key::Down);                // « Appeler mes parents »
    r.press(Key::Ok, Press::Long);     // actions
    r.press(Key::Down);                // Reporter à demain
    r.press(Key::Ok);
    CHECK_EQ(r.fake.calls.back(), std::string("postpone t2 2026-12-23"));
    CHECK_EQ(r.data.overdue.size(), static_cast<size_t>(2));
}

static void testSegmenter() {
    constexpr int kSecond = 1000 / Segmenter::kChunkMs;
    auto run = [](Segmenter& s, double db, int chunks) {
        int cuts = 0;
        for (int i = 0; i < chunks; i++) cuts += s.feed(db);
        return cuts;
    };
    // Speech: loud chunks with a short dip between syllables.
    auto talk = [](Segmenter& s, int chunks) {
        int cuts = 0;
        for (int i = 0; i < chunks; i++) cuts += s.feed(i % 10 == 9 ? -64 : -30);
        return cuts;
    };
    Segmenter s;
    CHECK_EQ(run(s, -65, kSecond), 0);  // room noise: nothing to send
    CHECK(!s.hasSpeech());
    CHECK_EQ(run(s, -30, kSecond), 0);  // talking
    CHECK(s.hasSpeech());
    CHECK_EQ(run(s, -64, kSecond / 2), 0);  // a short breath is no pause
    CHECK_EQ(run(s, -30, kSecond), 0);
    CHECK_EQ(run(s, -64, Segmenter::kPauseMs / Segmenter::kChunkMs), 1);  // pause: cut
    CHECK(!s.hasSpeech());
    CHECK_EQ(run(s, -64, 3 * kSecond), 0);  // silence alone never cuts

    // A long passage is cut at a shorter pause; speech never pausing at 50 s.
    Segmenter l;
    l.feed(-65);
    CHECK_EQ(talk(l, 21 * kSecond), 0);
    CHECK_EQ(run(l, -64, Segmenter::kShortPauseMs / Segmenter::kChunkMs + 1), 1);
    Segmenter m;
    m.feed(-65);
    CHECK_EQ(talk(m, 51 * kSecond), 1);

    // Talking from the very first chunk: speech counts after the first gap.
    Segmenter early;
    CHECK_EQ(run(early, -30, kSecond), 0);
    run(early, -64, 3);
    CHECK_EQ(run(early, -30, kSecond), 0);
    CHECK(early.hasSpeech());

    // Merging the answers.
    Dictation d;
    d.pending = 3;
    VoiceResult a = sampleVoice();
    addPassage(d, a);
    addPassage(d, VoiceResult{});  // offline
    addPassage(d, a);
    CHECK_EQ(d.pending, 0);
    CHECK_EQ(d.lost, 1);
    VoiceResult f = finalResult(d);
    CHECK_EQ(f.status, std::string("ok"));
    CHECK_EQ(f.drafts.size(), static_cast<size_t>(6));
    CHECK_EQ(f.transcript, a.transcript + " " + a.transcript);
    Dictation none;
    none.pending = 1;
    VoiceResult quota;
    quota.status = "to_parse";
    quota.error = "quota";
    addPassage(none, quota);
    CHECK_EQ(finalResult(none).status, std::string("to_parse"));
    CHECK_EQ(finalResult(none).error, std::string("quota"));
    CHECK_EQ(finalResult(Dictation{}).status, std::string("ok"));  // nothing said
}

static void testSetup() {
    // Form and helpers.
    auto f = setup::parseForm("ssid=Mon+r%C3%A9seau&pass=a%26b%3Dc&server=https%3A%2F%2Ffarouk.example.org%2F&empty=");
    CHECK_EQ(f["ssid"], std::string("Mon réseau"));
    CHECK_EQ(f["pass"], std::string("a&b=c"));
    CHECK_EQ(f["empty"], std::string(""));
    CHECK_EQ(setup::urlDecode("100%"), std::string("100%"));
    CHECK_EQ(setup::htmlEscape("<b a=\"x\">&'"), std::string("&lt;b a=&quot;x&quot;&gt;&amp;&#39;"));
    CHECK_EQ(setup::wifiQr("Farouk-4F2A", "a;b:c"), std::string("WIFI:T:WPA;S:Farouk-4F2A;P:a\\;b\\:c;;"));
    CHECK_EQ(setup::normalizeServer(" HTTPS://farouk.example.org/ "), std::string("https://farouk.example.org"));
    CHECK_EQ(setup::normalizeServer("http://192.168.1.10:8092"), std::string("http://192.168.1.10:8092"));
    CHECK_EQ(setup::normalizeServer("farouk.example.org"), std::string(""));
    CHECK_EQ(setup::normalizeServer("https://"), std::string(""));
    CHECK_EQ(setup::normalizeServer("https://a b"), std::string(""));

    // Screen: opens the access point, then « Associer » once done.
    Rig r;
    r.fake.isPaired = false;
    r.shell.openSetup();
    r.wait(10);
    CHECK_EQ(r.fake.calls.back(), std::string("setup"));
    CHECK(r.shell.keepAwake());
    r.render();
    r.fake.setup.phase = SetupState::Done;
    r.fake.setup.wifi = "Maison";
    r.wait(600);
    r.render();
    r.press(Key::Ok);
    CHECK_EQ(r.fake.calls[1], std::string("stop setup"));
    r.wait(10);
    CHECK_EQ(r.fake.calls.back(), std::string("pair"));  // the pairing screen asks for a code

    // BOOT cancels and closes the access point.
    Rig b;
    b.shell.openSetup();
    b.wait(10);
    b.press(Key::Back);
    CHECK_EQ(b.fake.calls.back(), std::string("stop setup"));
    CHECK(!b.shell.keepAwake());
}

static void testDictation() {
    Rig r;
    VoiceResult all = sampleVoice(), first = all, rest = all;
    first.transcript = "appeler le plombier mardi 9h urgent";
    first.drafts.resize(1);
    rest.transcript = "acheter du pain demain et réserver le resto pour samedi soir";
    rest.drafts.erase(rest.drafts.begin());
    r.press(Key::Back, Press::HoldStart);
    CHECK_EQ(r.fake.calls.back(), std::string("record"));
    CHECK(r.shell.keepAwake());
    // A pause: the first passage comes back while BOOT is still held.
    r.shell.takeRefresh();
    r.fake.passage(first);
    r.wait(10);
    CHECK(r.shell.takeRefresh() == Refresh::Partial);
    r.fake.voice = rest;
    r.press(Key::Back, Press::HoldEnd);  // stop sends the rest
    CHECK_EQ(r.fake.calls[1], std::string("stop"));
    r.press(Key::Down);
    r.press(Key::Ok, Press::Long);  // drop « Acheter du pain »
    r.press(Key::Ok);               // save the two others
    CHECK_EQ(r.fake.calls.back(), std::string("create 2"));

    // One passage lost: the others are still offered.
    Rig part;
    part.press(Key::Back, Press::HoldStart);
    part.fake.passage(VoiceResult{});
    part.fake.voice = rest;
    part.press(Key::Back, Press::HoldEnd);
    part.press(Key::Ok);
    CHECK_EQ(part.fake.calls.back(), std::string("create 2"));

    // A lost passage can be sent again from the validation: its tasks are
    // added to the ones kept (« Acheter du pain » removed before).
    Rig redo;
    redo.press(Key::Back, Press::HoldStart);
    redo.fake.passage(VoiceResult{});
    redo.fake.voice = rest;
    redo.press(Key::Back, Press::HoldEnd);
    redo.press(Key::Ok, Press::Long);  // drop « Acheter du pain »
    redo.press(Key::Down);             // the « renvoyer » row
    redo.fake.voice = first;
    redo.press(Key::Ok);
    CHECK_EQ(redo.fake.calls.back(), std::string("retry"));
    redo.press(Key::Ok);  // Réserver le resto + Appeler le plombier
    CHECK_EQ(redo.fake.calls.back(), std::string("create 2"));

    // One press starts, the next ends (BOOT released at once: still listening).
    Rig tap;
    tap.fake.recMs = 400;
    tap.fake.voice = sampleVoice();
    tap.press(Key::Back, Press::HoldStart);
    tap.press(Key::Back, Press::HoldEnd);
    CHECK_EQ(tap.fake.calls.back(), std::string("record"));
    CHECK(tap.shell.keepAwake());
    tap.fake.recMs = 9000;
    tap.press(Key::Ok);
    CHECK_EQ(tap.fake.calls.back(), std::string("stop"));
    tap.press(Key::Ok);
    CHECK_EQ(tap.fake.calls.back(), std::string("create 3"));
    // ● long cancels.
    Rig quit;
    quit.fake.recMs = 400;
    quit.press(Key::Back, Press::HoldStart);
    quit.press(Key::Back, Press::HoldEnd);
    quit.press(Key::Ok, Press::Long);
    CHECK_EQ(quit.fake.calls.back(), std::string("cancel"));
    CHECK(!quit.shell.keepAwake());

    // Offline: nothing analyzed; ● sends the kept audio again.
    Rig off;
    off.fake.voice = VoiceResult{};
    off.press(Key::Back, Press::HoldStart);
    off.press(Key::Back, Press::HoldEnd);
    off.fake.voice = sampleVoice();  // back online
    off.press(Key::Ok);
    CHECK_EQ(off.fake.calls.back(), std::string("retry"));
    off.press(Key::Ok);  // the validation: save the three
    CHECK_EQ(off.fake.calls.back(), std::string("create 3"));

    // Re-dictating from the validation screen replaces it.
    Rig again;
    again.fake.voice = sampleVoice();
    again.press(Key::Back, Press::HoldStart);
    again.press(Key::Back, Press::HoldEnd);
    again.press(Key::Back, Press::HoldStart);
    again.press(Key::Back, Press::HoldEnd);
    again.press(Key::Back);  // close the second validation: back on the launcher
    again.press(Key::Ok);    // the launcher opens Tâches
    again.press(Key::Ok);
    CHECK(again.shell.bannerActive());

    // Not paired: no dictation.
    Rig unpaired;
    unpaired.fake.isPaired = false;
    unpaired.press(Key::Back, Press::HoldStart);
    CHECK(unpaired.fake.calls.empty());
}

static void testSounds2() {
    Rig r;
    r.press(Key::Down);
    r.press(Key::Down);
    r.press(Key::Ok);  // Sons
    r.press(Key::Ok);  // play the vacuum
    CHECK_EQ(r.fake.playing, 0);
    CHECK(r.shell.keepAwake());
    r.press(Key::Up);
    r.press(Key::Up, Press::Repeat);
    CHECK_EQ(r.fake.vol, 60);
    r.press(Key::Down);
    CHECK_EQ(r.fake.vol, 55);
    r.press(Key::Ok, Press::Long);  // timer menu
    r.press(Key::Down);              // 15 min
    r.press(Key::Ok);
    CHECK_EQ(r.shell.soundMinutesLeft(), 15);
    r.press(Key::Back);  // leave: the sound goes on
    CHECK_EQ(r.fake.playing, 0);
    r.wait(15 * 60000);
    CHECK_EQ(r.fake.playing, -1);
    CHECK(!r.shell.keepAwake());
}

static void testUpdate() {
    Rig r;
    for (int i = 0; i < 3; i++) r.press(Key::Down);
    r.press(Key::Ok);  // Réglages
    for (int i = 0; i < 4; i++) r.press(Key::Down);
    r.press(Key::Ok);  // Mise à jour: checks at once
    CHECK(!r.fake.calls.empty() && r.fake.calls.back() == "check update");
    CHECK(r.fake.update.phase == UpdateState::Available);
    r.press(Key::Ok);  // install
    CHECK_EQ(r.fake.calls.back(), std::string("install update"));
    CHECK(r.shell.keepAwake());
    r.press(Key::Back);  // no way out while downloading
    r.fake.update.percent = 50;
    r.wait(600);
    r.fake.update.phase = UpdateState::Installed;
    r.wait(600);
    CHECK(r.fake.calls.back() != "restart");  // not before « Installée » is shown
    r.render();
    r.wait(600);  // queues the restart
    r.wait(10);   // runs it
    CHECK_EQ(r.fake.calls.back(), std::string("restart"));

    Rig upToDate;
    upToDate.fake.offer = "";
    for (int i = 0; i < 3; i++) upToDate.press(Key::Down);
    upToDate.press(Key::Ok);
    for (int i = 0; i < 4; i++) upToDate.press(Key::Down);
    upToDate.press(Key::Ok);
    CHECK(upToDate.fake.update.phase == UpdateState::UpToDate);
    upToDate.press(Key::Back);  // back to Réglages
    CHECK(!upToDate.shell.keepAwake());
}

static void testUsbDisk() {
    Rig r;
    r.press(Key::Down);
    r.press(Key::Down);
    r.press(Key::Ok);  // Sons
    r.press(Key::Up);  // wraps to « Carte SD sur l'ordinateur », after the sounds
    r.press(Key::Ok);
    CHECK_EQ(r.fake.calls.back(), std::string("usb disk"));
    CHECK(r.shell.keepAwake());
    r.fake.usb = UsbDisk::Connected;
    r.render();
    r.press(Key::Back);  // no way back but a restart
    CHECK_EQ(r.fake.calls.back(), std::string("usb disk"));
    r.press(Key::Ok);
    CHECK_EQ(r.fake.calls.back(), std::string("restart"));

    Rig none;
    none.fake.usb = UsbDisk::NoCard;
    none.press(Key::Down);
    none.press(Key::Down);
    none.press(Key::Ok);
    none.press(Key::Up);
    none.press(Key::Ok);
    none.fake.usb = UsbDisk::NoCard;  // the fake's startUsbDisk said Waiting
    none.render();
    none.press(Key::Back);  // no card: back to Sons
    CHECK(none.fake.calls.back() != "restart");
    CHECK(!none.shell.keepAwake());
}

static void testWeather() {
    Weather w;
    w.place = "Ville";
    CHECK(parseWeather(R"({"current":{"time":"2026-12-22T19:15","temperature_2m":6.9,"weather_code":2},
        "daily":{"time":["2026-12-22","2026-12-23","2026-12-24","2026-12-25","2026-12-26","2026-12-27"],"weather_code":[61,3,0,71,45,95],"temperature_2m_max":[12.3,11.6,9.2,3.1,6.0,14.4],
        "temperature_2m_min":[6.0,4.4,1.0,-2.3,2.0,9.0],"precipitation_probability_max":[75,3,0,60,5,90]}})", w));
    CHECK(w.valid);
    CHECK_EQ(w.temperature, 7);
    CHECK_EQ(w.updatedAt, std::string("19:15"));
    CHECK_EQ(w.place, std::string("Ville"));
    CHECK_EQ(w.days.size(), size_t(5));  // capped at kForecastDays
    CHECK_EQ(w.days[0].max, 12);
    CHECK_EQ(w.days[1].min, 4);
    CHECK_EQ(w.days[1].rain, 3);
    CHECK_EQ(w.days[3].min, -2);
    CHECK_EQ(w.days[4].date, std::string("2026-12-26"));
    CHECK(weatherPath("1", "2").find("forecast_days=5") != std::string::npos);
    CHECK_EQ(std::string(wmo::label(61)), std::string("Pluie faible"));
    CHECK(weatherPath("48.85", "2.35").find("latitude=48.85&longitude=2.35") != std::string::npos);
    Weather bad;
    CHECK(!parseWeather("{}", bad) && !bad.valid);
}

static void testPairing() {
    Rig r;
    for (int i = 0; i < 3; i++) r.press(Key::Down);  // Réglages
    r.press(Key::Ok);
    r.press(Key::Ok);  // Associer à Farouk
    r.wait(10);        // start: asks for a code
    CHECK_EQ(r.fake.calls.back(), std::string("pair"));
    r.wait(3100);
    CHECK_EQ(r.fake.calls.back(), std::string("poll"));
    r.fake.pollResult = 1;
    r.wait(3100);
    CHECK(!r.shell.keepAwake());
}

static void testSounds() {
    for (int p = 0; p < sounds::kCount; p++) {
        sounds::Generator g(p, 16000), same(p, 16000);
        std::vector<int16_t> a(32000), b(32000);
        g.fill(a.data(), a.size());
        same.fill(b.data(), b.size());
        CHECK(a == b);  // deterministic
        // After the 1 s fade-in: a steady, unclipped level.
        double sum = 0;
        int peak = 0;
        for (size_t i = 16000; i < a.size(); i++) {
            sum += static_cast<double>(a[i]) * a[i];
            peak = std::max(peak, std::abs(static_cast<int>(a[i])));
        }
        double db = 20 * std::log10(std::sqrt(sum / 16000) / 32768);
        CHECK(db > -30 && db < -6);
        CHECK(peak < 32000);
        CHECK(std::abs(static_cast<int>(a[0])) < 200);  // fades in, no click
        g.fadeOut(300);
        g.fill(a.data(), 6000);
        CHECK(g.done());
        CHECK(a[5999] == 0);
    }
    CHECK_EQ(std::string(sounds::name(sounds::Vacuum)), std::string("Aspirateur"));
}

int main() {
    testSounds();
    testDates();
    testCanvas();
    testModel();
    testCompleteWithUndo();
    testPostponeFromActions();
    testSegmenter();
    testSetup();
    testDictation();
    testPairing();
    testSounds2();
    testWeather();
    testUpdate();
    testUsbDisk();
    if (failures) {
        std::fprintf(stderr, "%d failure(s)\n", failures);
        return 1;
    }
    std::printf("core tests: OK\n");
    return 0;
}

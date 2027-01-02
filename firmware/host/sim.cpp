// Renders every screen to PNG (make firmware-sim): compare with the mockups
// in docs/eink/mockups before flashing.
#include <cstdio>
#include <string>

#include "fake.h"
#include "png.h"

using namespace farouk;

int main(int argc, char** argv) {
    std::string out = argc > 1 ? argv[1] : ".";
    static uint8_t frame[Canvas::kBytes];
    FakeServices fake;
    TodayData data = sampleData();
    Status status{"14:32", "14:30", true, 82, false, {}};
    Shell shell(fake, data, status);
    Canvas canvas(frame, false);
    uint32_t now = 1000;
    auto shot = [&](const char* name) {
        shell.render(canvas);
        std::string path = out + "/" + name + ".png";
        if (!writePng(canvas, path)) {
            std::fprintf(stderr, "cannot write %s\n", path.c_str());
            return false;
        }
        std::printf("%s\n", path.c_str());
        return true;
    };
    auto press = [&](Key k, Press p = Press::Short) {
        shell.handle({k, p}, now += 100);
        shell.tick(now += 10);
    };

    bool ok = shot("01-accueil");
    press(Key::Ok);  // Tâches
    ok &= shot("02-taches-aujourdhui");
    press(Key::Ok);  // complete the first task: undo banner
    ok &= shot("02b-taches-annuler");
    press(Key::Back);  // undo
    press(Key::Down);
    press(Key::Ok, Press::Long);
    ok &= shot("03-actions");
    press(Key::Back);
    press(Key::Up);
    press(Key::Up);  // tabs
    press(Key::Ok);  // À venir
    press(Key::Down);
    ok &= shot("02c-taches-a-venir");
    press(Key::Back, Press::HoldStart);
    ok &= shot("04-dictee");
    {
        // Continuous dictation: two passages back while BOOT is still held.
        farouk::VoiceResult all = sampleVoice(), first = all, second = all, last = all;
        first.drafts.resize(1);
        first.transcript = "Appeler le plombier mardi 9h, urgent.";
        second.transcript = "Acheter du pain demain.";
        last.transcript = "Et réserver le resto pour samedi soir.";
        second.drafts = {all.drafts[1]};
        last.drafts = {all.drafts[2]};
        fake.passage(first);
        fake.passage(second);
        fake.dict.pending = 1;
        shell.tick(now += 10);
        ok &= shot("04b-dictee-en-cours");
        fake.dict.pending = 0;
        fake.voice = last;
    }
    press(Key::Back, Press::HoldEnd);  // the last passage, then the validation
    ok &= shot("05-validation");
    status.charging = true;  // the longest status bar
    shell.markFull();
    ok &= shot("05b-validation-en-charge");
    status.charging = false;
    press(Key::Back);
    fake.voice = VoiceResult{};  // offline
    press(Key::Back, Press::HoldStart);
    press(Key::Back, Press::HoldEnd);
    ok &= shot("05c-dictee-non-analysee");
    press(Key::Back);  // abandon
    press(Key::Back, Press::HoldStart);
    fake.passage(VoiceResult{});  // a passage lost
    fake.voice = sampleVoice();
    press(Key::Back, Press::HoldEnd);
    press(Key::Up);  // the « renvoyer » row (last)
    ok &= shot("05d-validation-passage-perdu");
    press(Key::Back);
    press(Key::Back);  // home
    press(Key::Down);
    press(Key::Down);
    press(Key::Down);
    ok &= shot("01b-accueil-reglages");
    press(Key::Up);
    press(Key::Ok);  // Sons
    ok &= shot("09-sons");
    press(Key::Ok);  // play the vacuum
    press(Key::Up);
    press(Key::Up);
    ok &= shot("09b-sons-lecture");
    press(Key::Ok);  // stop
    press(Key::Up);
    ok &= shot("09c-sons-carte-sd");
    press(Key::Ok);
    fake.usb = UsbDisk::Connected;
    ok &= shot("09d-carte-sd-usb");
    fake.usb = UsbDisk::NoCard;
    shell.render(canvas);  // the screen reads the state when drawn
    press(Key::Back);
    fake.usb = UsbDisk::Off;
    press(Key::Down);
    press(Key::Ok);  // play the vacuum again
    press(Key::Up);
    press(Key::Up);
    press(Key::Back);
    ok &= shot("01c-accueil-son");
    press(Key::Down);
    press(Key::Ok);
    ok &= shot("07-reglages");
    for (int i = 0; i < 4; i++) press(Key::Down);
    press(Key::Ok);  // Mise à jour
    ok &= shot("10-mise-a-jour");
    press(Key::Ok);  // install
    fake.update.percent = 62;
    ok &= shot("10b-mise-a-jour-installation");
    fake.update = {};
    fake.update.phase = UpdateState::Failed;
    fake.update.error = "Le téléchargement a été interrompu. L'écran garde la version actuelle.";
    ok &= shot("10c-mise-a-jour-echec");
    fake.update = {};
    press(Key::Back);
    for (int i = 0; i < 3; i++) press(Key::Up);
    press(Key::Ok);  // Wi-Fi et serveur
    shell.tick(now += 600);
    ok &= shot("11-wifi-point-acces");
    fake.setup.phase = SetupState::Failed;
    fake.setup.wifi = "Maison";
    fake.setup.error = "Le Wi-Fi « Maison » refuse le mot de passe.";
    shell.tick(now += 600);
    ok &= shot("11b-wifi-echec");
    fake.setup.phase = SetupState::Connecting;
    shell.tick(now += 600);
    ok &= shot("11c-wifi-connexion");
    fake.setup.phase = SetupState::Done;
    fake.setup.server = "https://farouk.example.org";
    shell.tick(now += 600);
    ok &= shot("11d-wifi-regle");
    press(Key::Ok);  // paired already: back to the settings
    press(Key::Up);
    press(Key::Ok);  // pairing
    shell.tick(now += 10);
    ok &= shot("08-jumelage");
    shell.renderAmbient(canvas);
    ok &= writePng(canvas, out + "/06-veille.png");
    // With the weather (a captured Open-Meteo answer).
    status.weather.place = "Ville";
    parseWeather(R"({"current":{"time":"2026-12-22T19:15","temperature_2m":6.9,"weather_code":61},"daily":{
        "time":["2026-12-22","2026-12-23","2026-12-24","2026-12-25","2026-12-26","2026-12-27"],"weather_code":[61,3,0,71,45,95],"temperature_2m_max":[12.3,11.6,9.2,3.1,6.0,14.4],
        "temperature_2m_min":[6.0,4.4,1.0,-2.3,2.0,9.0],"precipitation_probability_max":[75,3,0,60,5,90]}})", status.weather);
    shell.renderAmbient(canvas);
    ok &= writePng(canvas, out + "/06b-veille-meteo.png");
    for (int code : {0, 2, 3, 45, 63, 73, 95}) {
        status.weather.code = code;
        shell.renderAmbient(canvas);
        ok &= writePng(canvas, out + "/06c-meteo-" + std::to_string(code) + ".png");
    }
    fake.playing = -1;
    std::printf("%s/06-veille.png\n", out.c_str());
    return ok ? 0 : 1;
}

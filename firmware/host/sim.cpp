// Renders every screen to PNG (make firmware-sim): compare with the mockups
// in docs/eink/mockups before flashing.
#include <cstdio>
#include <string>

#include "fake.h"
#include "png.h"

using namespace dory;

int main(int argc, char** argv) {
    std::string out = argc > 1 ? argv[1] : ".";
    static uint8_t frame[Canvas::kBytes];
    FakeServices fake;
    TodayData data = sampleData();
    Status status{"14:32", "14:30", true, 82, 0};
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
    fake.voice = sampleVoice();
    press(Key::Back, Press::HoldEnd);  // tick sends the recording
    ok &= shot("05-validation");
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
    press(Key::Back);
    ok &= shot("01c-accueil-son");
    press(Key::Down);
    press(Key::Ok);
    ok &= shot("07-reglages");
    press(Key::Ok);  // pairing
    shell.tick(now += 10);
    ok &= shot("08-jumelage");
    shell.renderAmbient(canvas);
    ok &= writePng(canvas, out + "/06-veille.png");
    fake.playing = -1;
    std::printf("%s/06-veille.png\n", out.c_str());
    return ok ? 0 : 1;
}

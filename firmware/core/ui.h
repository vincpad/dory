// Screens and navigation of the device (docs/eink/DESIGN.md). Portable: the
// platform (ESP-IDF or the host simulator) feeds button events and timers,
// implements Services, and pushes the rendered frame to the panel.
#pragma once
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

#include "canvas.h"
#include "model.h"
#include "segmenter.h"
#include "setup.h"
#include "weather.h"

namespace farouk {

enum class Key { Up, Down, Ok, Back };
// Short: released quickly. Long: ● held 0.8 s. Repeat: ▲▼ held.
// HoldStart / HoldEnd: BOOT held past 0.4 s, then released (dictation).
enum class Press { Short, Long, Repeat, HoldStart, HoldEnd };

struct Event {
    Key key;
    Press press;
};

enum class Refresh { None, Partial, Full };

struct Status {
    std::string time;  // « 14:32 », empty until the clock is set
    std::string syncedAt;
    bool online = false;
    int battery = -1;  // %, -1 unknown
    bool charging = false;  // on USB power, not full
    Weather weather;  // ambient screen
};

// Firmware update (OTA) from the Farouk server, run in the background by the
// platform; the screen polls it.
struct UpdateState {
    enum Phase { Idle, Checking, UpToDate, Available, Downloading, Installed, Failed };
    Phase phase = Idle;
    std::string version;  // offered (Available and after)
    int size = 0;         // bytes
    int percent = 0;      // Downloading
    std::string error;    // Failed: a French sentence
    bool operator==(const UpdateState& o) const {
        return phase == o.phase && version == o.version && size == o.size && percent == o.percent && error == o.error;
    }
};

// The microSD exposed to a computer over USB (mass storage).
enum class UsbDisk { Off, NoCard, Waiting, Connected };

// What the core asks of the platform. Network calls block (the UI shows a
// waiting screen first, see Shell::tick).
class Services {
public:
    virtual ~Services() = default;
    // Tasks (offline: queued and replayed by the platform; true = accepted).
    virtual bool completeTask(const Task& t) = 0;
    virtual bool postpone(const Task& t, const std::string& date) = 0;
    virtual bool setPriority(const Task& t, int priority) = 0;
    virtual bool deleteTask(const Task& t) = 0;
    // Dictation.
    virtual bool startRecording() = 0;
    virtual void stopRecording() = 0;
    virtual void cancelRecording() = 0;
    virtual uint32_t recordingMs() = 0;
    virtual int recordingLevel() = 0;  // 0..100
    // Continuous dictation: each passage (cut at a pause) is sent while the
    // recording goes on; stopRecording sends the rest. The answers so far.
    virtual Dictation dictation() = 0;
    // Sends again the passages of the last dictation that failed (kept until
    // the next recording); false if there are none.
    virtual bool retryDictation() = 0;
    virtual bool createTasks(const std::vector<Draft>& drafts, const std::string& transcript) = 0;
    // Pairing and settings.
    virtual bool paired() = 0;
    virtual std::string startPairing() = 0;  // the code, "" on failure
    virtual int pollPairing() = 0;            // 0 pending, 1 paired, -1 failed
    virtual std::string wifiName() = 0;
    virtual std::string version() = 0;
    virtual bool flipped() = 0;
    virtual void setFlipped(bool f) = 0;
    virtual std::string space() = 0;  // "" = every space
    virtual void setSpace(const std::string& id) = 0;
    // Sounds: the microSD's files, then the generated ones (core/sounds.h),
    // by index in soundList(); played until stopped.
    struct SoundItem {
        std::string name, detail;
    };
    virtual std::vector<SoundItem> soundList() = 0;
    virtual bool playSound(int index) = 0;
    virtual void stopSound() = 0;
    virtual int playingSound() = 0;  // index, -1 when silent
    virtual int volume() = 0;        // 0..100
    virtual void setVolume(int v) = 0;
    // Firmware update: checkUpdate and installUpdate return at once; restart
    // boots the installed version.
    virtual void checkUpdate() = 0;
    virtual void installUpdate() = 0;
    virtual UpdateState updateState() = 0;
    virtual void restart() = 0;
    // Releases the microSD and exposes it over USB until restart().
    virtual void startUsbDisk() = 0;
    virtual UsbDisk usbDiskState() = 0;
    // Wi-Fi and server setup: opens the device's access point and setup
    // page; stopSetup closes them (back to the saved Wi-Fi).
    virtual void startSetup() = 0;
    virtual SetupState setupState() = 0;
    virtual void stopSetup() = 0;
};

class Shell;

class View {
public:
    virtual ~View() = default;
    virtual void render(Canvas& c, Shell& s) = 0;
    virtual void handle(Event e, Shell& s) = 0;
    virtual void tick(uint32_t nowMs, Shell& s) {}
    virtual bool keepAwake() const { return false; }
    // Dictation (BOOT held) is refused on this screen (it is already one).
    virtual bool dictation() const { return false; }
    // Closed when a new dictation starts (result or message of the previous one).
    virtual bool dismissOnDictation() const { return false; }
};

class Shell {
public:
    Shell(Services& services, TodayData& data, Status& status);

    void handle(Event e, uint32_t nowMs);
    // Timers and deferred work. Call after the frame was shown: work queued
    // by a screen (e.g. sending a recording) runs here, so the waiting screen
    // is already on the panel.
    void tick(uint32_t nowMs);
    void render(Canvas& c);
    void renderAmbient(Canvas& c);
    // What the last changes need; resets to None.
    Refresh takeRefresh();
    bool keepAwake() const;
    // Data or status changed (sync): redraw.
    void dataChanged() { markPartial(); }

    // For screens.
    Services& services() { return services_; }
    TodayData& data() { return data_; }
    Status& status() { return status_; }
    uint32_t now() const { return now_; }
    void push(std::unique_ptr<View> v);
    // Wi-Fi and server setup (at boot when no Wi-Fi is saved).
    void openSetup();
    void pop();
    void replace(std::unique_ptr<View> v);
    void home();
    void markPartial();
    void markFull() { refresh_ = Refresh::Full; }
    void later(std::function<void()> work) { work_.push_back(std::move(work)); }
    // Undo banner: the action runs after 5 s unless BOOT cancels it.
    void deferred(std::string label, std::function<void()> commit, std::string hiddenTaskId);
    bool hidden(const std::string& taskId) const;
    // Sound timer: stops the sound after `minutes` (0 = no timer).
    void setSoundTimer(int minutes);
    int soundMinutesLeft() const;  // 0 when no timer
    bool bannerActive() const { return !banner_.empty(); }
    const std::string& banner() const { return banner_; }
    void commitPending();
    void removeTask(const std::string& id);

private:
    Services& services_;
    TodayData& data_;
    Status& status_;
    std::vector<std::unique_ptr<View>> stack_;
    std::vector<std::function<void()>> work_;
    Refresh refresh_ = Refresh::Full;
    uint32_t now_ = 0;
    std::string banner_, hiddenId_;
    std::function<void()> pending_;
    uint32_t pendingAt_ = 0;
    uint32_t soundStopAt_ = 0;  // 0 = no timer
};

// Shared drawing pieces.
namespace draw {
void statusBar(Canvas& c, const std::string& title, const Status& st);
void footer(Canvas& c, const std::string& line1, const std::string& line2);
void checkbox(Canvas& c, int x, int y, int size, Color col);
std::string upper(std::string_view s);
}  // namespace draw

std::unique_ptr<View> makeLauncher();

}  // namespace farouk

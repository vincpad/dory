// The device's implementation of farouk::Services: Farouk server calls (queued
// when offline), sync of the task list, pairing, settings. Audio: audio.h.
#pragma once
#include <mutex>
#include <string>
#include <vector>

#include "sdcard.h"
#include "ui.h"

class Platform : public farouk::Services {
public:
    farouk::TodayData data;
    farouk::Status status;

    void loadCache();
    // Replays queued actions, then fetches the list (ETag). True if it changed.
    // Blocks: for the sleep cycle and the console.
    bool sync();
    // The same in a background task, so the screens keep answering while the
    // network is slow: requestSync wakes it, applyPending (main loop) takes
    // its results. True if the data or the weather changed.
    void startWorker();
    void requestSync(bool weather);
    bool applyPending();
    bool flushQueue();
    // Weather from Open-Meteo for the saved place (none: no weather). True if fetched.
    bool refreshWeather();
    uint32_t weatherAtMs = 0;

    bool completeTask(const farouk::Task& t) override;
    bool postpone(const farouk::Task& t, const std::string& date) override;
    bool setPriority(const farouk::Task& t, int priority) override;
    bool deleteTask(const farouk::Task& t) override;
    bool startRecording() override;
    void stopRecording() override;
    void cancelRecording() override;
    uint32_t recordingMs() override;
    int recordingLevel() override;
    farouk::Dictation dictation() override;
    bool retryDictation() override;
    bool createTasks(const std::vector<farouk::Draft>& drafts, const std::string& transcript) override;
    bool paired() override;
    std::string startPairing() override;
    int pollPairing() override;
    std::string wifiName() override;
    std::string version() override;
    bool flipped() override;
    void setFlipped(bool f) override;
    std::string space() override;
    void setSpace(const std::string& id) override;
    std::vector<SoundItem> soundList() override;
    bool playSound(int index) override;
    void stopSound() override;
    int playingSound() override;
    int volume() override;
    void setVolume(int v) override;
    void checkUpdate() override;
    void installUpdate() override;
    farouk::UpdateState updateState() override;
    void restart() override;
    void startUsbDisk() override;
    farouk::UsbDisk usbDiskState() override;
    void startSetup() override;
    farouk::SetupState setupState() override;
    void stopSetup() override;

    void unpair();

private:
    struct Action {
        std::string method, path, body;
    };
    // Sends now, or queues when there is no connection. True unless refused.
    bool act(const char* method, const std::string& path, const std::string& body);
    struct Fetched {
        bool today = false, weather = false;
        int status = 0;
        std::string body, etag, weatherBody;
    };
    Fetched fetch(bool today, bool weather);
    bool apply(Fetched& f);
    static void workerTask(void* self);
    std::mutex mu_;  // queue_, etag_, pending_ (worker and main loop)
    Fetched pending_;
    bool wantWeather_ = false;
    void* worker_ = nullptr;
    std::vector<Action> queue_;
    std::string etag_, pairingId_, pairingSecret_;
    // Continuous dictation: the voice task sends each passage (audio.h).
    static void voiceTask(void* self);
    void sendPassage(size_t from, size_t to, uint32_t gen);
    std::mutex voiceMu_;  // dict_, dictGen_, and audio's passage state
    farouk::Dictation dict_;
    struct Range {
        size_t from, to;
    };
    std::vector<Range> lost_, retry_;  // failed passages (PCM in audio's buffer)
    uint32_t dictGen_ = 0;
    bool dictActive_ = false;
    void* voice_ = nullptr;
    int resumeSound_ = -1;  // sound paused by a dictation
    int playing_ = -1;      // index in soundList()
public:
    void scanSounds();  // microSD files (at boot, and the « sd » console command)
private:
    std::vector<sdcard::WavInfo> files_;
    void resumeSound();
};

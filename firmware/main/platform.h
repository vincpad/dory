// The device's implementation of dory::Services: Dory server calls (queued
// when offline), sync of the task list, pairing, settings. Audio: audio.h.
#pragma once
#include <string>
#include <vector>

#include "sdcard.h"
#include "ui.h"

class Platform : public dory::Services {
public:
    dory::TodayData data;
    dory::Status status;

    void loadCache();
    // Replays queued actions, then fetches the list (ETag). True if it changed.
    bool sync();
    bool flushQueue();
    // Weather from Open-Meteo for the saved place (none: no weather). True if fetched.
    bool refreshWeather();
    uint32_t weatherAtMs = 0;

    bool completeTask(const dory::Task& t) override;
    bool postpone(const dory::Task& t, const std::string& date) override;
    bool setPriority(const dory::Task& t, int priority) override;
    bool deleteTask(const dory::Task& t) override;
    bool startRecording() override;
    void stopRecording() override;
    void cancelRecording() override;
    uint32_t recordingMs() override;
    int recordingLevel() override;
    dory::VoiceResult sendRecording() override;
    bool createTasks(const std::vector<dory::Draft>& drafts, const std::string& transcript) override;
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
    dory::UpdateState updateState() override;
    void restart() override;
    void startUsbDisk() override;
    dory::UsbDisk usbDiskState() override;

    void unpair();

private:
    struct Action {
        std::string method, path, body;
    };
    // Sends now, or queues when there is no connection. True unless refused.
    bool act(const char* method, const std::string& path, const std::string& body);
    std::vector<Action> queue_;
    std::string etag_, pairingId_, pairingSecret_;
    int resumeSound_ = -1;  // sound paused by a dictation
    int playing_ = -1;      // index in soundList()
public:
    void scanSounds();  // microSD files (at boot, and the « sd » console command)
private:
    std::vector<sdcard::WavInfo> files_;
    void resumeSound();
};

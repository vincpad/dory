// Fake platform for the simulator and the tests: records calls, answers
// with canned data, never touches a network.
#pragma once
#include <string>
#include <vector>

#include "ui.h"

struct FakeServices : farouk::Services {
    std::vector<std::string> calls;
    bool isPaired = true, ok = true, flip = false;
    std::string spaceId, pairCode = "K7P4QX";
    int pollResult = 0;
    uint32_t recMs = 7000;
    int level = 55;
    farouk::VoiceResult voice;  // answer to the last passage, sent by stopRecording
    farouk::Dictation dict;     // passages answered so far

    bool completeTask(const farouk::Task& t) override { calls.push_back("complete " + t.id); return ok; }
    bool postpone(const farouk::Task& t, const std::string& d) override { calls.push_back("postpone " + t.id + " " + d); return ok; }
    bool setPriority(const farouk::Task& t, int p) override { calls.push_back("priority " + t.id + " " + std::to_string(p)); return ok; }
    bool deleteTask(const farouk::Task& t) override { calls.push_back("delete " + t.id); return ok; }
    bool startRecording() override {
        calls.push_back("record");
        dict = {};
        return true;
    }
    void stopRecording() override {
        calls.push_back("stop");
        passage(voice);
        dict.done = true;
    }
    void cancelRecording() override { calls.push_back("cancel"); }
    // A passage answered during the recording (after a pause).
    void passage(const farouk::VoiceResult& r) {
        dict.pending++;
        farouk::addPassage(dict, r);
    }
    uint32_t recordingMs() override { return recMs; }
    int recordingLevel() override { return level; }
    farouk::Dictation dictation() override { return dict; }
    farouk::SetupState setup;
    void startSetup() override {
        calls.push_back("setup");
        setup.phase = farouk::SetupState::Waiting;
        setup.apName = "Farouk-4F2A";
        setup.apPassword = "kmrtwqpz";
        setup.address = "http://192.168.4.1";
    }
    farouk::SetupState setupState() override { return setup; }
    void stopSetup() override {
        calls.push_back("stop setup");
        setup = {};
    }
    bool retryDictation() override {
        calls.push_back("retry");
        if (dict.lost == 0) return false;
        dict.lost = 0;
        passage(voice);
        dict.done = true;
        return true;
    }
    bool createTasks(const std::vector<farouk::Draft>& d, const std::string&) override {
        calls.push_back("create " + std::to_string(d.size()));
        return ok;
    }
    bool paired() override { return isPaired; }
    std::string startPairing() override { calls.push_back("pair"); return pairCode; }
    int pollPairing() override { calls.push_back("poll"); return pollResult; }
    std::string wifiName() override { return "Maison"; }
    std::string version() override { return "0.6.0"; }
    bool flipped() override { return flip; }
    void setFlipped(bool f) override { flip = f; }
    std::string space() override { return spaceId; }
    void setSpace(const std::string& id) override { spaceId = id; }
    int playing = -1, vol = 50;
    std::vector<SoundItem> soundList() override {
        return {{"Aspirateur", "Carte SD · 2 min 14 s"}, {"Aspirateur (généré)", "Généré sur l'écran"},
                {"Bruit blanc", "Généré sur l'écran"}, {"Bruit rose", "Généré sur l'écran"},
                {"Bruit brun", "Généré sur l'écran"}};
    }
    bool playSound(int p) override { calls.push_back("play " + std::to_string(p)); playing = p; return true; }
    void stopSound() override { calls.push_back("stop sound"); playing = -1; }
    int playingSound() override { return playing; }
    int volume() override { return vol; }
    void setVolume(int v) override { vol = v; }
    // Update: checkUpdate answers at once with `offer` (empty = up to date).
    std::string offer = "v0.7.0";
    farouk::UpdateState update;
    void checkUpdate() override {
        calls.push_back("check update");
        update = {};
        update.phase = offer.empty() ? farouk::UpdateState::UpToDate : farouk::UpdateState::Available;
        update.version = offer;
        update.size = 1431488;
    }
    void installUpdate() override {
        calls.push_back("install update");
        update.phase = farouk::UpdateState::Downloading;
        update.percent = 0;
    }
    farouk::UpdateState updateState() override { return update; }
    void restart() override { calls.push_back("restart"); }
    farouk::UsbDisk usb = farouk::UsbDisk::Off;
    void startUsbDisk() override {
        calls.push_back("usb disk");
        usb = farouk::UsbDisk::Waiting;
    }
    farouk::UsbDisk usbDiskState() override { return usb; }
};

// The data of the mockups (docs/eink/mockups), « now » = Tuesday 22 December 2026.
inline farouk::TodayData sampleData() {
    farouk::TodayData d;
    d.date = "2026-12-22";
    d.timezone = "Europe/Paris";
    d.valid = true;
    d.spaces = {{"sp-pro", "Pro"}, {"sp-perso", "Perso"}};
    d.projects = {{"inbox", "Boîte de réception"}, {"maison", "Maison"}, {"noel", "Noël"}};
    d.overdue = {
        {"t1", "Passer la serpillière", "2026-12-19", "", "Maison", "", 4, false},
        {"t2", "Appeler mes parents", "2026-12-20", "14:00", "Boîte de réception", "", 4, false},
        {"t3", "Finir la fontaine", "2026-12-21", "15:21", "Maison", "", 4, false},
    };
    d.today = {
        {"t4", "Vider la machine à laver", "2026-12-22", "09:00", "Maison", "", 4, false},
        {"t5", "Choisir les photos du pêle-mêle", "2026-12-22", "", "Noël", "", 4, false},
        {"t6", "Photo Lena pour le médaillon", "2026-12-22", "", "Noël", "", 4, false},
    };
    d.upcoming = {
        {"t7", "Faire la valise pour Noël", "2026-12-23", "", "Boîte de réception", "", 4, false},
        {"t8", "Réserver le resto", "2026-12-26", "19:00", "Boîte de réception", "", 2, true},
    };
    return d;
}

inline farouk::VoiceResult sampleVoice() {
    farouk::VoiceResult v;
    v.status = "ok";
    v.transcript = "appeler le plombier mardi 9h urgent, acheter du pain demain et réserver le resto pour samedi soir";
    v.drafts = {
        {"Appeler le plombier", "2026-12-29", "09:00", "inbox", R"({"title":"Appeler le plombier"})", 1},
        {"Acheter du pain", "2026-12-23", "", "inbox", R"({"title":"Acheter du pain"})", 4},
        {"Réserver le resto", "2026-12-26", "19:00", "inbox", R"({"title":"Réserver le resto"})", 4},
    };
    return v;
}

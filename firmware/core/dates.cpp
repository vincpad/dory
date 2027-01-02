#include "dates.h"

#include <cstdio>

namespace farouk::dates {
namespace {

const char* kShortDays[] = {"dim.", "lun.", "mar.", "mer.", "jeu.", "ven.", "sam."};
const char* kLongDays[] = {"dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi"};
const char* kShortMonths[] = {"janv.", "févr.", "mars", "avr.", "mai", "juin",
                              "juil.", "août", "sept.", "oct.", "nov.", "déc."};
const char* kLongMonths[] = {"janvier", "février", "mars", "avril", "mai", "juin",
                             "juillet", "août", "septembre", "octobre", "novembre", "décembre"};

bool parse(std::string_view s, int& y, int& m, int& d) {
    if (s.size() != 10 || s[4] != '-' || s[7] != '-') return false;
    auto num = [&](size_t at, size_t len, int& out) {
        out = 0;
        for (size_t i = at; i < at + len; i++) {
            if (s[i] < '0' || s[i] > '9') return false;
            out = out * 10 + (s[i] - '0');
        }
        return true;
    };
    return num(0, 4, y) && num(5, 2, m) && num(8, 2, d) && m >= 1 && m <= 12 && d >= 1 && d <= 31;
}

// Howard Hinnant's days_from_civil / civil_from_days.
long daysFromCivil(int y, int m, int d) {
    y -= m <= 2;
    long era = (y >= 0 ? y : y - 399) / 400;
    long yoe = y - era * 400;
    long doy = (153 * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
    long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    return era * 146097 + doe - 719468;
}

void civilFromDays(long z, int& y, int& m, int& d) {
    z += 719468;
    long era = (z >= 0 ? z : z - 146096) / 146097;
    long doe = z - era * 146097;
    long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    long mp = (5 * doy + 2) / 153;
    d = static_cast<int>(doy - (153 * mp + 2) / 5 + 1);
    m = static_cast<int>(mp < 10 ? mp + 3 : mp - 9);
    y = static_cast<int>(yoe + era * 400 + (m <= 2));
}

std::string capitalize(std::string s) {
    if (!s.empty() && s[0] >= 'a' && s[0] <= 'z') s[0] = static_cast<char>(s[0] - 'a' + 'A');
    return s;
}

}  // namespace

std::string addDays(std::string_view date, int n) {
    int y, m, d;
    if (!parse(date, y, m, d)) return std::string(date);
    civilFromDays(daysFromCivil(y, m, d) + n, y, m, d);
    char buf[11];
    std::snprintf(buf, sizeof buf, "%04d-%02d-%02d", y, m, d);
    return buf;
}

int weekday(std::string_view date) {
    int y, m, d;
    if (!parse(date, y, m, d)) return -1;
    long z = daysFromCivil(y, m, d);
    return static_cast<int>(z >= -4 ? (z + 4) % 7 : (z + 5) % 7 + 6);
}

std::string formatDue(std::string_view date, std::string_view today) {
    if (date == today) return "Aujourd'hui";
    if (date == addDays(today, 1)) return "Demain";
    if (date == addDays(today, -1)) return "Hier";
    int y, m, d;
    if (!parse(date, y, m, d)) return std::string(date);
    return std::string(kShortDays[weekday(date)]) + " " + std::to_string(d) + " " + kShortMonths[m - 1];
}

std::string weekdayName(std::string_view date) {
    int wd = weekday(date);
    return wd < 0 ? std::string() : capitalize(kLongDays[wd]);
}

std::string dayMonth(std::string_view date) {
    int y, m, d;
    if (!parse(date, y, m, d)) return std::string(date);
    return std::to_string(d) + " " + kLongMonths[m - 1];
}

std::string shortDayMonth(std::string_view date) {
    int y, m, d;
    if (!parse(date, y, m, d)) return std::string(date);
    return std::to_string(d) + " " + kShortMonths[m - 1];
}

std::string longDate(std::string_view date) {
    int wd = weekday(date);
    if (wd < 0) return std::string(date);
    return capitalize(kLongDays[wd]) + " " + dayMonth(date);
}

std::string dayHeading(std::string_view date, std::string_view today) {
    std::string l = longDate(date);
    if (date == today) return "Aujourd'hui · " + l;
    if (date == addDays(today, 1)) return "Demain · " + l;
    return l;
}

std::string nextMonday(std::string_view date) {
    int wd = weekday(date);
    if (wd < 0) return std::string(date);
    int delta = (8 - wd) % 7;
    return addDays(date, delta == 0 ? 7 : delta);
}

}  // namespace farouk::dates

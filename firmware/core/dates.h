// French date labels, same rules as web/src/lib/dates.ts. Dates are local
// calendar dates "YYYY-MM-DD" (never instants).
#pragma once
#include <string>
#include <string_view>

namespace farouk::dates {

std::string addDays(std::string_view date, int n);
// 0 = Sunday … 6 = Saturday; -1 for an invalid date.
int weekday(std::string_view date);
// « Aujourd'hui », « Demain », « Hier » or « sam. 19 déc. ».
std::string formatDue(std::string_view date, std::string_view today);
// « Samedi 19 décembre ».
std::string longDate(std::string_view date);
// « Mardi » and « 22 décembre » (ambient screen).
std::string weekdayName(std::string_view date);
std::string dayMonth(std::string_view date);
// « 19 déc. ».
std::string shortDayMonth(std::string_view date);
// « Demain · Dimanche 20 décembre » (grouped lists).
std::string dayHeading(std::string_view date, std::string_view today);
// Next Monday strictly after date (« Reporter à lundi »).
std::string nextMonday(std::string_view date);

}  // namespace farouk::dates

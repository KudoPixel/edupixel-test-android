function parseAcademicDate(value, label) {
  const date = new Date(value + 'T00:00:00Z');
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value) || !Number.isFinite(date.getTime())
      || date.toISOString().slice(0, 10) !== value) {
    throw new Error(`تاریخ ${label} سال تعلیمی نامعتبر است.`);
  }

  return date;
}

function formatAcademicYear(startDate, endDate) {
  const start = parseAcademicDate(startDate, 'شروع');
  const end = parseAcademicDate(endDate, 'پایان');
  const yearIn = (calendar, date) => new Intl.DateTimeFormat('fa-AF', {
    calendar, numberingSystem: 'arabext', year: 'numeric', timeZone: 'UTC'
  }).formatToParts(date).find(part => part.type === 'year').value;

  const solarYear = yearIn('persian', start);
  const lunarStart = yearIn('islamic-civil', start);
  const lunarEnd = yearIn('islamic-civil', end);
  const lunarYears = lunarStart === lunarEnd ? lunarStart : `${lunarStart} - ${lunarEnd}`;
  return `${solarYear} (${lunarYears} هجری قمری)`;
}

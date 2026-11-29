async function renderGrade12(data) {
  const pageTemplate = await loadUpperTemplate('grade12');
  // Use the order of the earliest grade in which each subject appears.
  const subjects = new Map();
  for (const grade of ['10', '11', '12']) {
    for (const student of data.enrollments) {
      const record = grade === '12' ? student : student.history[grade];
      for (const subject of record?.report.subjects ?? []) {
        subjects.set(subject.subject_id, subject.subject_name);
      }
    }
  }
  for (const subject of data.subjects) {
    if (!subjects.has(subject.subject_id)) subjects.set(subject.subject_id, subject.subject_name);
  }

  const columns = chunks([...subjects], 20);
  for (const [offset, group] of chunks(data.enrollments, 2).entries()) {
    for (const slots of columns) {
      const page = pageTemplate.content.firstElementChild.cloneNode(true);
      fillUpperHeader(page, data, true);

      const ledger = page.querySelector('.ledger-wrap');
      if (group.length !== 1) ledger.after(ledger.cloneNode(true));
      page.querySelectorAll('.ledger-wrap').forEach((section, index) => {
        fillGrade12Ledger(section, group[index], slots, offset * 2 + index + 1, data.classroom);
      });
      pages.append(page);
    }
  }
}

function fillGrade12Ledger(section, student, slots, index, classroom) {
  const table = section.querySelector('table');
  const heads = table.querySelectorAll('.row-h-top .v-text-sm');
  for (let i = 0; i < 20; i++) heads[i].textContent = slots[i]?.[1] ?? '';
  const rows = [...table.tBodies[0].rows];
  fillUpperIdentity(rows[0], student, index);

  const tenth = student?.history['10'];
  const eleventh = student?.history['11'];
  const annual = student?.report.summary;
  const first = student?.report.term_1;
  const exam = student?.report.term_2;
  const [total, average] = threeYearTotals(student);
  fillUpperCell(rows[0].cells[39], total);
  fillUpperCell(rows[0].cells[40], average);

  const periods = [
    [tenth, tenth?.report.summary, 'final_score', 15, 'combined', true],
    [eleventh, eleventh?.report.summary, 'final_score', 2, 'combined', true],
    [student, first, 'term1_score', 3, 'term1', true],
    [student, exam, 'term2_score', 1, 'term2', true],
    [student, annual, 'final_score', 1, 'combined', false]
  ];
  periods.forEach(([record, stats, field, start, attendanceTerm, decision], i) => {
    const row = rows[i];
    const bySubject = new Map(record?.report.subjects.map(subject => [subject.subject_id, subject[field]]));
    for (let j = 0; j < 20; j++) fillUpperCell(row.cells[start + j], number(bySubject.get(slots[j]?.[0])));
    fillUpperCell(row.cells[start + 20], number(stats?.total_score));
    fillUpperCell(row.cells[start + 21], number(stats?.average_score));
    if (decision) {
      const outcome = i === 3 ? annual : stats;
      fillUpperCell(row.cells[start + 22], resultNames[outcome?.result_code]);
      fillUpperCell(row.cells[start + 23], letters[outcome?.letter_grade_code]);
    }
    const attendanceStart = start + (i === 0 ? 26 : decision ? 24 : 22);
    const days = record && (i < 2 ? record : classroom);
    const instructional = !days ? null : attendanceTerm === 'combined'
      ? annualInstructionalDays(days) : days[attendanceTerm + '_instructional_days'];
    fillUpperCell(row.cells[attendanceStart], number(instructional));
    ['present','absent','sick','leave'].forEach((key, j) => {
      const value = attendanceTerm === 'combined'
        ? [attendance(record, 'term1', key, j), attendance(record, 'term2', key, j)]
        : [attendance(record, attendanceTerm, key, j)];
      fillUpperCell(row.cells[attendanceStart + j + 1], number(value.every(n => n != null)
        ? value.reduce((sum, n) => sum + n, 0) : null));
    });
  });
  fillUpperCell(rows[0].cells[13], tenth?.academic_year_name);
  fillUpperCell(rows[1].cells[0], eleventh?.academic_year_name);
  fillUpperCell(rows[2].cells[0], student && classroom.academic_year_name);
}

async function loadUpperTemplate(file) {
  const response = await fetch('/reports/' + file + '-template.html' + location.search);
  if (!response.ok) throw new Error('قالب چاپ دریافت نشد.');
  const source = new DOMParser().parseFromString(await response.text(), 'text/html');
  const style = document.createElement('style');
  style.textContent = source.querySelector('style').textContent;
  document.head.append(style);

  return source.querySelector('template');
}

function fillUpperHeader(page, data, annual) {
  const {start_date:firstYear,end_date:lastYear} = data.classroom;
  const titles = page.querySelector('.header-titles').children;
  titles[1].textContent = 'ریاست معارف ' + data.settings.province;
  titles[2].textContent = 'آمریت معارف ' + data.settings.education_office;
  titles[3].textContent = data.settings.school_name;
  const labels = page.querySelector('.class-bar').children;
  labels[0].textContent = 'صنف: ' + data.classroom.name;
  labels[1].textContent = 'سال تعلیمی: ' + formatAcademicYear(firstYear, lastYear);
  labels[2].textContent = 'نگران صنف: ' + (data.classroom.homeroom_teacher_name ?? '');
  const counter = page.querySelector('.page-counter');
  if (counter) counter.textContent = 'صفحه ' + number(pages.children.length + 1);
  page.querySelector('.footer-sig-item span').textContent = 'تائید مدیر ' + data.settings.school_name;
  const counts = page.querySelector('.summary-mini');
  counts.dataset.summary = '';
  while (counts.rows.length > 1) counts.deleteRow(1);
  renderSummary(page, data, annual);

}

function fillUpperCell(cell, value) {
  (cell.querySelector('span') ?? cell).textContent = value ?? '';
}

function fillUpperIdentity(row, student, index) {
  const identity = [student && number(index), student?.first_name, student?.first_name_en,
    student?.last_name, '', student?.father_name, student?.father_name_en,
    student?.grandfather_name, student?.asas_number, student?.national_id, '', '',
    student?.permanent_residence];
  identity.forEach((value, i) => { if (i !== 10 && i !== 11) fillUpperCell(row.cells[i], value); });
  for (const [column, calendar] of [[10, 'persian'], [11, 'gregory']]) {
    const date = student?.birth_date && new Date(student.birth_date + 'T00:00:00Z');
    const spans = row.cells[column].querySelectorAll('span');
    const parts = date && Number.isFinite(+date) ? new Intl.DateTimeFormat('fa-AF', {
      calendar, numberingSystem: 'arabext', year:'numeric', month:'numeric', day:'numeric', timeZone:'UTC'
    }).formatToParts(date) : [];
    ['year','month','day'].forEach((type, i) => { spans[i].textContent = parts.find(x => x.type === type)?.value ?? ''; });
  }
  if (student?.photo_path) {
    const image = document.createElement('img');
    image.src = '/api/students/' + student.student_id + '/photo';
    image.alt = 'عکس شاگرد';
    row.querySelector('.photo-cell').replaceChildren(image);
  }

}

function threeYearTotals(student) {
  const reports = [student?.history['10']?.report, student?.history['11']?.report, student?.report];
  const totals = reports.map(report => report?.summary).filter(stats => stats?.graded_subject_count > 0);
  const total = totals.reduce((sum, stats) => sum + stats.total_score, 0);
  const count = totals.reduce((sum, stats) => sum + stats.graded_subject_count, 0);
  return count ? [number(total), number(total / count)] : ['', ''];
}

async function renderUpperSummary(data, threeYears) {
  const template = await loadUpperTemplate(threeYears ? 'grade12-summary' : 'grade10-11-summary');
  const capacity = template.content.querySelector('.ledger-wrap tbody').rows.length;
  const groups = chunks(data.enrollments, capacity);
  for (const [pageIndex, students] of groups.entries()) {
    const page = template.content.firstElementChild.cloneNode(true);
    fillUpperHeader(page, data, threeYears || data.term === 'TERM_2');
    const footer = {
      class: data.classroom.name,
      count: number(data.enrollments.length),
      pages: number(groups.length),
      teacher: data.classroom.homeroom_teacher_name ?? ''
    };
    for (const field of page.querySelectorAll('[data-summary-footer]')) {
      field.textContent = footer[field.dataset.summaryFooter];
    }
    const rows = page.querySelector('.ledger-wrap tbody').rows;
    students.forEach((student, index) => {
      const stats = student.report.summary;
      const date = student.birth_date ? new Date(student.birth_date + 'T00:00:00Z') : null;
      const birth = date && Number.isFinite(+date) ? new Intl.DateTimeFormat('fa-AF', {
        calendar: 'persian', numberingSystem: 'arabext', day: 'numeric', month: 'numeric', year: 'numeric', timeZone: 'UTC'
      }).formatToParts(date) : [];
      const birthFields = ['day', 'month', 'year'].map(type => birth.find(part => part.type === type)?.value);
      const fields = [number(pageIndex * capacity + index + 1), student.first_name, student.father_name,
        student.grandfather_name, student.asas_number, student.national_id, ...(!threeYears ? birthFields : []), student.permanent_residence,
        number(stats.total_score), number(stats.average_score), resultNames[stats.result_code],
        letters[stats.letter_grade_code], ...(threeYears ? threeYearTotals(student) : [])];
      fields.forEach((value, column) => fillUpperCell(rows[index].cells[column], value));
    });
    pages.append(page);
  }
}

async function renderGrade10And11(data) {
  const template = await loadUpperTemplate('grade10-11');
  const annual = data.term === 'TERM_2';
  for (const [pageIndex, students] of chunks(data.enrollments, 3).entries()) {
    for (const subjects of chunks(data.subjects, 20)) {
      const page = template.content.firstElementChild.cloneNode(true);
      fillUpperHeader(page, data, annual);
      const table = page.querySelector('.ledger-table');
      const heads = table.querySelectorAll('.row-h-top .v-text-sm');
      for (let i = 0; i < 20; i++) heads[i].textContent = subjects[i]?.subject_name ?? '';
      const body = table.tBodies[0];
      const prototype = [...body.rows];
      body.replaceChildren();
      for (let index = 0; index < 3; index++) {
        const student = students[index];
        const rows = prototype.map(row => row.cloneNode(true));
        fillUpperIdentity(rows[0], student, pageIndex * 3 + index + 1);
        const report = student?.report;
        const grades = new Map(report?.subjects.map(subject => [subject.subject_id, subject]));
        const stats = [report?.term_1, annual ? report?.term_2 : null, annual ? report?.summary : null];
        for (const [period, field] of ['term1_score','term2_score','final_score'].entries()) {
          const row = rows[period];
          const start = period === 0 ? 14 : 1;
          for (let i = 0; i < 20; i++) {
            fillUpperCell(row.cells[start + i], number(period === 0 || annual ? grades.get(subjects[i]?.subject_id)?.[field] : null));
          }
          fillUpperCell(row.cells[start + 20], number(stats[period]?.total_score));
          fillUpperCell(row.cells[start + 21], number(stats[period]?.average_score));
          if (period < 2) {
            const result = period === 0 ? stats[0] : stats[2];
            fillUpperCell(row.cells[start + 22], resultNames[result?.result_code]);
            fillUpperCell(row.cells[start + 23], letters[result?.letter_grade_code]);
          }
          const attendanceStart = start + (period < 2 ? 24 : 22);
          if (student && (period === 0 || annual)) {
            const classroom = data.classroom;
            fillUpperCell(row.cells[attendanceStart], number(period === 2 ? annualInstructionalDays(classroom)
              : classroom[period === 0 ? 'term1_instructional_days' : 'term2_instructional_days']));
            ['present','absent','sick','leave'].forEach((key, i) => {
              const first = attendance(student, 'term1', key, i);
              const second = attendance(student, 'term2', key, i);
              const value = period === 0 ? first : period === 1 ? second
                : first != null && second != null ? first + second : null;
              fillUpperCell(row.cells[attendanceStart + i + 1], number(value));
            });
          }
        }
        body.append(...rows);
      }
      pages.append(page);
    }
  }
}

async function renderUpperReview(data, threeYears) {
  const template = await loadUpperTemplate(threeYears ? 'grade12-review' : 'grade10-11-review');
  const listSource = await fetch('/reports/' + (threeYears ? 'grade12' : 'grade10-11')
    + '-summary-template.html' + location.search);
  if (!listSource.ok) throw new Error('ظرفیت فهرست جدول نتیجه دریافت نشد.');
  const listTemplate = new DOMParser().parseFromString(await listSource.text(), 'text/html').querySelector('template');
  const capacity = listTemplate.content.querySelector('.ledger-wrap tbody').rows.length;
  const page = template.content.firstElementChild.cloneNode(true);
  const count = data.enrollments.length;
  const subjects = new Set(data.subjects.map(subject => subject.subject_id));
  if (threeYears) {
    for (const student of data.enrollments) {
      for (const entry of Object.values(student.history)) {
        for (const subject of entry.report.subjects) subjects.add(subject.subject_id);
      }
    }
  }
  const year = formatAcademicYear(data.classroom.start_date, data.classroom.end_date);
  const stats = new Map(periodStatistics(threeYears ? {...data, term: 'TERM_2'} : data));
  const values = new Map([
    ['تعداد داخله', number(count)], ['سال تعلیمی', year],
    ['صفحات فهرست', number(chunks(data.enrollments, capacity).length)],
    ['صفحات جدول', number(chunks(data.enrollments, threeYears ? 2 : 3).length * chunks([...subjects], 20).length)],
    ['تعداد شاگردان از شماره ۱ الی', count ? number(count) : ''], ['از شماره ۱ الی', count ? number(count) : '']
  ]);
  const previous = [...new Set(data.enrollments.map(row => row.previous_class).filter(Boolean))].join('، ');
  const province = 'ریاست معارف ' + data.settings.province;
  const sections = [...page.querySelectorAll('.opinion-box')];
  for (const [index, section] of sections.entries()) {
    const expert = threeYears && index === 5;
    const restricted = expert || (!threeYears && index === 3);
    const meta = section.querySelector('.head-meta');
    if (expert) {
      meta.children[1].textContent = province;
      meta.children[2].textContent = '';
      meta.children[3].textContent = '';
    } else {
      const pills = meta.querySelectorAll('.val-pill');
      pills[0].textContent = data.classroom.name;
      pills[1].textContent = year;
      meta.children[1].textContent = data.settings.school_name;
    }
    const previousSlot = section.querySelector('.opinion-text .blank-slot');
    if (previousSlot && !threeYears && !restricted) previousSlot.textContent = previous;
    for (const label of section.querySelectorAll('td.lbl')) {
      const name = label.textContent.trim().replace(/:$/, '');
      const target = label.nextElementSibling;
      if (!target?.classList.contains('num')) continue;
      if (expert && !['سال تعلیمی','تعداد داخله','صفحات فهرست','صفحات جدول'].includes(name)) continue;
      const value = values.get(name);
      const resultCount = stats.get(name === 'فارغ' ? 'ارتقا صنف' : name);
      target.textContent = value ?? (!restricted && resultCount != null ? number(resultCount) : '');
    }
    const signatures = section.querySelectorAll('.sig-name');
    const fields = ['committee_member_1','committee_member_2','committee_member_3','head_teacher','academic_director'];
    signatures.forEach((signature, i) => { signature.textContent = data.settings[fields[i]] ?? ''; });
    for (const sign of section.querySelectorAll('strong')) {
      sign.textContent = sign.parentElement.textContent.startsWith('نگران')
        ? data.classroom.homeroom_teacher_name ?? '' : data.settings.principal ?? '';
    }
  }
  for (const sign of page.querySelectorAll('.final-box span, .sig-item span')) {
    if (sign.textContent === 'تائیدی آمریت معارف حوزه دوازدهم') {
      sign.textContent = 'تائیدی آمریت معارف ' + data.settings.education_office;
    }
    if (sign.textContent.includes('ریاست معارف شهر کابل')) {
      sign.textContent = sign.textContent.replace('ریاست معارف شهر کابل', province);
    }
  }
  pages.append(page);
}

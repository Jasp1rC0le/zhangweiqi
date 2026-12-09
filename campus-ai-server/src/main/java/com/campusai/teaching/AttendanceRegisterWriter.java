package com.campusai.teaching;

import com.campusai.teaching.AttendanceRegisterService.Row;
import com.campusai.teaching.AttendanceRegisterService.Snapshot;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Component
public class AttendanceRegisterWriter {
    public static final String MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int TERM_WEEKS = 20;
    private static final int FIRST_WEEK_COLUMN = 5;
    private static final int WEEK_ROW = 5;
    private static final int DATE_ROW = 6;
    private static final int TIME_ROW = 7;
    private static final int FIRST_STUDENT_ROW = 8;
    private static final String[] ROSTER_LABELS = {"序号", "学号", "姓名", "学生院系", "行政班级"};
    private static final String LEGEND = "✓ 按时   × 旷课   迟 迟到1课时   早 早退1课时   事 事假   公 公假   病 病假   假 未分类请假   未 未点名   待 未开课";

    private record WeekSlot(int week, Row lesson) {}
    private record MarkKey(String studentId, String lessonId) {}
    private record Styles(CellStyle title, CellStyle info, CellStyle header, CellStyle grid,
                          CellStyle date, CellStyle time, CellStyle detailDate, Map<String,CellStyle> marks) {}

    public byte[] write(Snapshot snapshot) throws IOException {
        var book = new SXSSFWorkbook(200);
        book.setCompressTempFiles(true);
        try (book; var out = new ByteArrayOutputStream()) {
            Styles styles = styles(book);
            var courses = new LinkedHashMap<String, List<Row>>();
            for (var row : snapshot.rows()) courses.computeIfAbsent(row.courseId(), ignored -> new ArrayList<>()).add(row);
            int sheetNumber = 1;
            for (var rows : courses.values()) {
                var lessons = new LinkedHashMap<String, Row>();
                var people = new TreeMap<String, Row>();
                var marks = new HashMap<MarkKey, Row>();
                for (var row : rows) {
                    lessons.putIfAbsent(row.lessonId(), row);
                    people.put(row.studentNumber() + "|" + row.studentId(), row);
                    marks.put(new MarkKey(row.studentId(), row.lessonId()), row);
                }
                List<WeekSlot> slots = weekSlots(lessons.values());
                for (int start = 0; start < slots.size(); start += 40) {
                    var block = slots.subList(start, Math.min(start + 40, slots.size()));
                    String name = WorkbookUtil.createSafeSheetName(rows.get(0).course());
                    if (name.length() > 22) name = name.substring(0, 22);
                    writeRoster(book, book.createSheet(name + "-" + sheetNumber++), snapshot,
                            rows.get(0), people.values(), marks, block, styles);
                }
            }
            writeDetails(book, snapshot, styles);
            book.setActiveSheet(0);
            book.write(out);
            return out.toByteArray();
        } finally {
            book.dispose();
        }
    }

    private static List<WeekSlot> weekSlots(Collection<Row> lessons) {
        var weeks = new TreeMap<Integer, List<Row>>();
        for (int week = 1; week <= TERM_WEEKS; week++) weeks.put(week, new ArrayList<>());
        for (var lesson : lessons) {
            long days = ChronoUnit.DAYS.between(lesson.firstMonday(), lesson.startsAt().atZone(ZONE).toLocalDate());
            int week = Math.toIntExact(Math.floorDiv(days, 7) + 1);
            weeks.computeIfAbsent(week, ignored -> new ArrayList<>()).add(lesson);
        }
        var columns = new ArrayList<WeekSlot>();
        weeks.forEach((week, items) -> {
            if (items.isEmpty()) columns.add(new WeekSlot(week, null));
            else items.stream().sorted(Comparator.comparing(Row::startsAt).thenComparing(Row::lessonId))
                    .forEach(lesson -> columns.add(new WeekSlot(week, lesson)));
        });
        return columns;
    }

    private static void writeRoster(Workbook book, Sheet sheet, Snapshot snapshot, Row course,
                                    Collection<Row> people, Map<MarkKey, Row> marks, List<WeekSlot> slots, Styles style) {
        configure(sheet, FIRST_WEEK_COLUMN, FIRST_STUDENT_ROW, slots.size() > 28 ? 2 : 1);
        int last = FIRST_WEEK_COLUMN + slots.size();
        merged(sheet, 0, 0, last, course.semester() + "  " + course.course() + " 点名册", style.title(), 26);
        var classes = people.stream().map(Row::className).distinct().toList();
        String classNames = String.join(" / ", classes.stream().limit(6).toList());
        if (classes.size() > 6) classNames += " 等 " + classes.size() + " 个班";
        int split = Math.max(8, last - 4);
        merged(sheet, 1, 0, split, "教学班：" + classNames, style.info(), classes.size() > 3 ? 32 : 22);
        merged(sheet, 1, split + 1, last, "本表人数：" + people.size(), style.info(), 0);
        merged(sheet, 2, 0, last, "任课教师：" + course.teacher() + "    学分：—    课程类别：—    考核方式：—", style.info(), 20);
        merged(sheet, 3, 0, last, "查询日期：" + snapshot.filter().from() + " 至 " + snapshot.filter().to()
                + "    " + filterLabel(snapshot.filter()), style.info(), 20);
        merged(sheet, 4, 0, last, LEGEND, style.info(), 20);

        var weeks = sheet.createRow(WEEK_ROW);
        var dates = sheet.createRow(DATE_ROW);
        var times = sheet.createRow(TIME_ROW);
        weeks.setHeightInPoints(17);
        dates.setHeightInPoints(16);
        times.setHeightInPoints(16);
        for (int col = 0; col < FIRST_WEEK_COLUMN; col++) headerLabel(sheet, col, ROSTER_LABELS[col], style.header());
        headerLabel(sheet, last, "修读方式", style.header());
        for (int index = 0; index < slots.size(); index++) {
            int col = FIRST_WEEK_COLUMN + index;
            WeekSlot slot = slots.get(index);
            boolean first = index == 0 || slots.get(index - 1).week() != slot.week();
            cell(weeks, col, first ? (slot.week() > 0 ? slot.week() : "调课") : "", style.header());
            var date = dates.createCell(col);
            var time = times.createCell(col);
            date.setCellStyle(style.date());
            time.setCellStyle(style.time());
            if (slot.lesson() != null) {
                var start = slot.lesson().startsAt().atZone(ZONE);
                date.setCellValue(start.toLocalDate());
                time.setCellValue(start.toLocalTime().toSecondOfDay() / 86400.0);
            }
            sheet.setColumnWidth(col, (slot.lesson() == null ? 5 : 9) * 256);
            if (first) {
                int end = index + 1;
                while (end < slots.size() && slots.get(end).week() == slot.week()) end++;
                if (end > index + 1) sheet.addMergedRegion(new CellRangeAddress(WEEK_ROW, WEEK_ROW, col, FIRST_WEEK_COLUMN + end - 1));
            }
        }

        int line = FIRST_STUDENT_ROW;
        int sequence = 1;
        for (var person : people) {
            var row = sheet.createRow(line++);
            row.setHeightInPoints(person.className().length() > 22 ? 28 : 19);
            cell(row, 0, sequence++, style.grid());
            cell(row, 1, studentNumber(person.studentNumber()), style.grid());
            cell(row, 2, person.studentName(), style.grid());
            cell(row, 3, department(person.college()), style.grid());
            cell(row, 4, person.className(), style.grid());
            for (int index = 0; index < slots.size(); index++) {
                var lesson = slots.get(index).lesson();
                var mark = lesson == null ? null : marks.get(new MarkKey(person.studentId(), lesson.lessonId()));
                String value = lesson == null ? "" : mark == null ? "—" : symbol(mark);
                cell(row, FIRST_WEEK_COLUMN + index, value,
                        mark == null || !mark.started() ? style.grid() : style.marks().getOrDefault(mark.status(), style.grid()));
            }
            cell(row, last, "—", style.grid());
        }
        int[] widths = {6, 16, 12, 21, 25};
        for (int col = 0; col < widths.length; col++) sheet.setColumnWidth(col, widths[col] * 256);
        sheet.setColumnWidth(last, 11 * 256);
        sheet.setRepeatingRows(new CellRangeAddress(0, TIME_ROW, -1, -1));
        sheet.setRepeatingColumns(new CellRangeAddress(-1, -1, 0, FIRST_WEEK_COLUMN - 1));
        book.setPrintArea(book.getSheetIndex(sheet), 0, last, 0, line - 1);
    }

    private static void writeDetails(Workbook book, Snapshot snapshot, Styles style) {
        final int absenceColumn = 13;
        var sheet = book.createSheet("记录明细");
        configure(sheet, 4, 4, 1);
        merged(sheet, 0, 0, absenceColumn, "考勤记录 " + snapshot.filter().from() + " 至 " + snapshot.filter().to(), style.title(), 26);
        merged(sheet, 1, 0, absenceColumn, snapshot.scope() + "    " + filterLabel(snapshot.filter()), style.info(), 20);
        var heading = sheet.createRow(3);
        String[] labels = {"课程日期", "课程", "任课教师", "学期", "学号", "姓名", "学生院系", "行政班级", "状态", "请假分类", "点名完成", "课次编号", "课程编号", "折算课时"};
        for (int col = 0; col < labels.length; col++) {
            cell(heading, col, labels[col], style.header());
            sheet.setColumnWidth(col, (col == 1 || col == 7 ? 30 : col == 11 || col == 12 ? 39 : 20) * 256);
        }
        heading.setHeightInPoints(23);
        int line = 4;
        for (var item : snapshot.rows()) {
            var row = sheet.createRow(line++);
            row.setHeightInPoints(20);
            var date = row.createCell(0);
            date.setCellValue(item.startsAt().atZone(ZONE).toLocalDateTime());
            date.setCellStyle(style.detailDate());
            String[] values = {item.course(), item.teacher(), item.semester(), studentNumber(item.studentNumber()),
                    item.studentName(), department(item.college()), item.className(), item.started() ? status(item.status()) : "未开课",
                    item.status().equals("EXCUSED") ? LeaveTypes.label(item.leaveType()) : "",
                    item.finalized() ? "已完成" : "待完成", item.lessonId(), item.courseId()};
            for (int index = 0; index < values.length; index++) cell(row, index + 1, values[index], style.grid());
            var hours = row.createCell(absenceColumn);
            hours.setCellStyle(style.grid());
            if (item.absenceHours() != null) hours.setCellValue(item.absenceHours());
            else if (item.started() && "ABSENT".equals(item.status())) hours.setCellValue("待核对");
        }
        sheet.setAutoFilter(new CellRangeAddress(3, Math.max(3, line - 1), 0, absenceColumn));
        sheet.setRepeatingRows(new CellRangeAddress(3, 3, -1, -1));
        if (snapshot.rows().isEmpty()) merged(sheet, 4, 0, absenceColumn, "所选范围暂无记录", style.info(), 24);
    }

    private static void configure(Sheet sheet, int cols, int rows, int pagesWide) {
        sheet.setDisplayGridlines(false);
        sheet.createFreezePane(cols, rows);
        sheet.setFitToPage(true);
        var print = sheet.getPrintSetup();
        print.setLandscape(true);
        print.setPaperSize(PrintSetup.A3_PAPERSIZE);
        print.setFitWidth((short) pagesWide);
        print.setFitHeight((short) 0);
    }

    private static Styles styles(Workbook book) {
        var format = book.createDataFormat();
        CellStyle date = style(book, false, true, IndexedColors.BLACK, 9);
        date.setDataFormat(format.getFormat("m/d"));
        CellStyle time = style(book, false, true, IndexedColors.BLACK, 9);
        time.setDataFormat(format.getFormat("hh:mm"));
        CellStyle detailDate = style(book, false, true, IndexedColors.BLACK, 10);
        detailDate.setDataFormat(format.getFormat("yyyy-mm-dd hh:mm"));
        CellStyle info = style(book, false, false, IndexedColors.BLACK, 10);
        info.setAlignment(HorizontalAlignment.LEFT);
        return new Styles(style(book, true, false, IndexedColors.BLACK, 14), info,
                style(book, true, true, IndexedColors.BLACK, 10), style(book, false, true, IndexedColors.BLACK, 10),
                date, time, detailDate, Map.of(
                "ON_TIME", style(book, false, true, IndexedColors.DARK_GREEN, 10),
                "ABSENT", style(book, true, true, IndexedColors.DARK_RED, 10),
                "EXCUSED", style(book, false, true, IndexedColors.INDIGO, 10)));
    }

    private static CellStyle style(Workbook book, boolean bold, boolean bordered, IndexedColors ink, int size) {
        var result = book.createCellStyle();
        var font = book.createFont();
        font.setFontName("Microsoft YaHei");
        font.setFontHeightInPoints((short) size);
        font.setBold(bold);
        font.setColor(ink.getIndex());
        result.setFont(font);
        result.setWrapText(true);
        result.setVerticalAlignment(VerticalAlignment.CENTER);
        result.setAlignment(HorizontalAlignment.CENTER);
        if (bordered) {
            result.setBorderBottom(BorderStyle.THIN);
            result.setBorderTop(BorderStyle.THIN);
            result.setBorderLeft(BorderStyle.THIN);
            result.setBorderRight(BorderStyle.THIN);
        }
        return result;
    }

    private static void cell(org.apache.poi.ss.usermodel.Row row, int col, Object value, CellStyle style) {
        var cell = row.createCell(col);
        if (value instanceof Number number) cell.setCellValue(number.doubleValue());
        else cell.setCellValue(Objects.toString(value, ""));
        cell.setCellStyle(style);
    }

    private static void merged(Sheet sheet, int row, int first, int last, String value, CellStyle style, int height) {
        var line = sheet.getRow(row);
        if (line == null) line = sheet.createRow(row);
        if (height > 0) line.setHeightInPoints(height);
        cell(line, first, value, style);
        if (last > first) sheet.addMergedRegion(new CellRangeAddress(row, row, first, last));
    }

    private static void headerLabel(Sheet sheet, int col, String text, CellStyle style) {
        cell(sheet.getRow(WEEK_ROW), col, text, style);
        cell(sheet.getRow(DATE_ROW), col, "", style);
        cell(sheet.getRow(TIME_ROW), col, "", style);
        sheet.addMergedRegion(new CellRangeAddress(WEEK_ROW, TIME_ROW, col, col));
    }

    private static String studentNumber(String value) {
        return value == null || value.isBlank() || Set.of("#N/A", "#REF!", "#VALUE!", "N/A").contains(value.strip().toUpperCase(Locale.ROOT))
                ? "—" : value;
    }

    private static String department(String value) {
        return value == null || value.isBlank() || "中德".equals(value.strip()) ? "—" : value;
    }

    static String symbol(Row row) {
        if (!row.started()) return "待";
        return switch (row.status()) {
            case "ON_TIME" -> "✓";
            case "ABSENT" -> "×";
            case "LATE" -> "迟";
            case "EARLY_LEAVE" -> "早";
            case "EXCUSED" -> switch (row.leaveType()) {
                case "PERSONAL" -> "事";
                case "OFFICIAL" -> "公";
                case "SICK" -> "病";
                default -> "假";
            };
            default -> "未";
        };
    }

    static String status(String value) {
        return switch (value) {
            case "ON_TIME" -> "按时";
            case "ABSENT" -> "旷课";
            case "LATE" -> "迟到";
            case "EARLY_LEAVE" -> "早退";
            case "EXCUSED" -> "请假";
            default -> "未点名";
        };
    }

    private static String filterLabel(AttendanceRegisterService.Filter filter) {
        String status = filter.status().equals("ALL") ? "全部" : status(filter.status());
        String type = filter.leaveType().equals("ALL") ? "全部" : LeaveTypes.label(filter.leaveType());
        return "状态：" + status + "    假别：" + type
                + (filter.lessonIds().isEmpty() ? "" : "    已选 " + filter.lessonIds().size() + " 节")
                + (filter.search().isEmpty() ? "" : "    学生检索：" + filter.search());
    }
}

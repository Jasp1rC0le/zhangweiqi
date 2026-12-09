package com.campusai.teaching;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

/** Read instructions contain filters, never executable queries or previously returned database rows. */
final class CampusDataReads {
    static final String DOMAIN = "CAMPUS_DATA";
    static final int MAX_READS = 4;
    static final String GUIDE = """
        用户可用自己的话组合查询或比较多个条件。单一传统考勤查询仍用上述结构。需要比较两个时间、并查几个数据源、用个性化条件试算、或延续 previousReads 中的一个条件时，使用以下组合格式，不能丢掉半句。
        {"domain":"DATA_READS","operation":"REPORT","reads":[{"tool":"ATTENDANCE","view":"STUDENT","metric":"LATE","time":{"mode":"RANGE","from":"YYYY-MM-DD","to":"YYYY-MM-DD"}},{"tool":"SCHEDULE","from":"YYYY-MM-DD","to":"YYYY-MM-DD","selection":"FIRST","detail":"LOCATION"}]}
        每次1至4项。REPORT并列解答；COMPARE恰好2项，顺序为第一项减去第二项，比较同口径数值（“本周比上周”先本周后上周）。不要合并两个日期成一个范围。INTERSECT求同时符合两项的人或班级、课程、教师；FIRST_ONLY求仅在第一项中出现的对象。两项都用ATTENDANCE、相同grouping（STUDENTS/CLASSES/COURSES/TEACHERS）、具体metric；不做排行，不把各自前20名求交集。单个查询涉及并列考勤指标，用options.metrics；比较两个不同周同一指标用两项。每项只选以下工具：
        ATTENDANCE 比课时用measure=HOURS，比次数省略measure。使用上述 view、className、student、teacher、course、grouping、metric、records、requestState、leaveType、hourCriteria、time、options。可省略未限制的字段；grouping默认SUMMARY，records默认ATTENDANCE，time默认CURRENT。查已提交请假用LEAVE_REQUESTS；迟到与旷课等分别统计，不替换成全班人次。查班级名册用DIRECTORY，正式教学课表用CALENDAR。
        SCHEDULE 查本人已保存或授权课表。from/to 是北京时间的确切日期（最多14天），period=ALL/AM/PM/EVENING，selection=ALL/FIRST/LAST/NEXT/PREVIOUS/CURRENT/REMAINING，detail=SUMMARY/TIME/LOCATION/TEACHER/COUNT/COURSES/PERIODS/FREE/DURATION，course可选，view=STUDENT或TEACHER。不要把班级或他人的安排改成个人课表。
        NIGHT 查晚点名。text逐字摘取用户问题中描述夜间打卡的完整分句，保留班级、对象和日期；后续问句可用prior沿用已选范围。不要将课堂签到作为晚点名。
        COURSE_RISK 查本人每门课距旷课比例多远或试算。course是用户指明的课程名称，未指定留空；numerator/denominator默认为1/3，inclusive默认true；extraHours是明确的新增课时整数；nextLesson=true表示再缺一次实际课次，要按那次实际课时计算。不能把两次大课擅自当两课时。如果单说“那门课”并且有上一条的单门课程，用已核对的上次课程。
        PUBLIC 查本校已公布的办事、场馆、校历等资料。topic逐字摘取原句的完整公开分句，例如“图书馆周三几点关闭”，不要改写成笼统的开放时间，不要包含私人查询条件。单独的一般公开问题仍走OTHER。没有依据不要生成截止日期、地点或政策。
        所有工具均只读。原句中的姓名、班级、课程不可虚构；统计页仅能用ATTENDANCE，且固定范围继续生效。用户明确要写入不能用组合查询当成执行回执。
        previousReads 是本次会话的既有查询条件（不含数据）。按其中的 index（从1开始）用 {"prior":2} 重读第二项，或 {"prior":2,"metric":"ABSENT"} 修改条件后重读；未指明的限制从该项继承。不同话题不带prior，不能凭空引用学生或课程。每项可用 excerpt 逐字摘录原问题中的分句以区分主语。
        对模糊指代给 clarification 并具体指出缺少的课程、比较对象或日期。不得输出 SQL、任意表名、数据行、回答文案或副作用操作。
        """;
    private static final Map<String,Set<String>> ALLOWED = Map.of(
        "ATTENDANCE", Set.of("view","className","student","teacher","course","grouping","metric","records","requestState","leaveType","hourCriteria","time","options","measure"),
        "SCHEDULE", Set.of("view","from","to","period","selection","detail","course"),
        "NIGHT", Set.of("text","date","view","className"),
        "COURSE_RISK", Set.of("course","numerator","denominator","inclusive","extraHours","nextLesson","semester","asOf","focusId"),
        "PUBLIC", Set.of("topic")
    );
    private static final Pattern MULTI = Pattern.compile("分别|对比|相较|相比|比.{0,12}(?:多|少|差|高|低)|差(?:了)?多少|相差|各(?:多|少|多少)|顺便|另外(?:再|也)?|同时(?:查|看|告诉)|以及|(?:还|也)(?:想知道|帮我查|帮我看)|哪(?:个|一)?周(?:多|少|更)");
    private static final Pattern DATES = Pattern.compile("本周|这周|上周|下周|本月|这个月|上个月|上月|这学期|上学期|本学期|昨天|今天|明天");
    private static final List<Pattern> TOPICS = List.of(Pattern.compile("晚点名|宿舍打卡|今晚.{0,10}打卡"), Pattern.compile("课表|第[一二1-9]节|下一节|明天.{0,5}课"), Pattern.compile("迟到|早退|缺勤|旷课|考勤|请假"), Pattern.compile("图书馆|校历|寒假|暑假|开馆|闭馆|报修"));
    static boolean multiple(String question) {
        if (MULTI.matcher(question).find()) return true;
        if (!question.matches("(?s).*(?:和|与|跟|、|，|,|；|;|然后).*")) return false;
        return TOPICS.stream().filter(p->p.matcher(question).find()).limit(2).count()==2 ||
                DATES.matcher(question).results().map(m->m.group()).distinct().limit(2).count()==2;
    }
    static boolean compoundShortcut(String question) {
        // "我今晚还有谁没打卡" and "那两门课分别在哪里" still belong to their native reader.
        return multiple(question) && (TOPICS.stream().filter(p->p.matcher(question).find()).limit(2).count()==2
            || DATES.matcher(question).results().map(m->m.group()).distinct().limit(2).count()==2
            || question.matches("(?s).*(?:顺便|另外|然后|同时查|还想知道).*"));
    }
    record Step(String tool, Map<String,Object> args, String excerpt) {
        Map<String,Object> remember() {
            var copy=new LinkedHashMap<String,Object>(args);copy.put("tool",tool);return Collections.unmodifiableMap(copy);
        }
    }
    record Plan(String operation, List<Step> steps) {}
    record Scalar(BigDecimal value, String unit) {}
    record Result(String heading, String text, Scalar scalar, Map<String,Object> memory, List<Map<String,String>> sources) {
        Result(String heading,String text,Scalar scalar,Map<String,Object> memory) { this(heading,text,scalar,memory,List.of()); }
    }
    static Plan decode(Map<?,?> raw, List<Map<String,Object>> history, String question) {
        if (!raw.keySet().equals(Set.of("domain","operation","reads")) || !(raw.get("operation") instanceof String op)
                || !Set.of("REPORT","COMPARE","INTERSECT","FIRST_ONLY").contains(op) || !(raw.get("reads") instanceof List<?> list)
                || list.isEmpty() || list.size()>MAX_READS || !"REPORT".equals(op)&&list.size()!=2) throw invalid("查询组合需要一至四项，比较或名单交叉需要两项");
        var steps=new ArrayList<Step>();
        for(Object item:list) {
            if (!(item instanceof Map<?,?> m)) throw invalid("每项查询都需要工具与条件");
            var fields=fields(m);
            if(fields.containsKey("focusId"))throw invalid("不能指定数据库课程编号");
            Object index=fields.remove("prior");Map<String,Object> prior=Map.of();
            if(index==null){
                int inherited=inheritedIndex(fields,steps.size(),list.size(),history,question);
                if(inherited>0)index=inherited;
            }
            if(index!=null) {
                int n=integer(index,1,MAX_READS,"prior");
                if(n>history.size())throw invalid("引用的上一次查询不存在");
                prior=history.get(n-1);
            }
            Object tool=fields.remove("tool");if(tool==null)tool=prior.get("tool");
            if(!(tool instanceof String name)||!ALLOWED.containsKey(name)||!prior.isEmpty()&&!name.equals(prior.get("tool")))throw invalid("未知或不匹配的查询工具");
            Object clause=fields.remove("excerpt");
            if(clause!=null&&(!(clause instanceof String text)||text.isBlank()||text.length()>500||!compact(question).contains(compact(text))))throw invalid("分句需要来自原问题");
            var args=new LinkedHashMap<String,Object>(prior);args.remove("tool");
            if("ATTENDANCE".equals(name)&&fields.containsKey("metric")&&!Objects.equals(fields.get("metric"),args.get("metric"))) {
                args.remove("options");args.remove("hourCriteria");args.remove("leaveType");
            }
            if("COURSE_RISK".equals(name)&&(fields.containsKey("extraHours")||fields.containsKey("nextLesson"))){args.remove("extraHours");args.remove("nextLesson");}
            if("COURSE_RISK".equals(name)&&fields.containsKey("course")&&!Objects.equals(args.get("course"),fields.get("course")))args.remove("focusId");
            if(!prior.isEmpty()){
                for(String key:List.of("course","className","student","teacher","text","topic")) {
                    if("$PREVIOUS".equals(fields.get(key)) || "".equals(fields.get(key)) &&
                        !Objects.toString(prior.get(key),"").isEmpty() &&
                        question.matches("(?s).*(?:照旧|保留原来|沿用|范围不变|日期不变|同样的比较).*"))fields.remove(key);
                }
                if(fields.get("time") instanceof Map<?,?> time && "INHERIT".equals(time.get("mode")))fields.remove("time");
            }
            args.putAll(fields);
            if(!ALLOWED.get(name).containsAll(args.keySet()))throw invalid("该工具不接受这些字段");
            steps.add(new Step(name,Collections.unmodifiableMap(args),clause==null?question:(String)clause));
        }
        return verifySetMeaning(op,steps,question);
    }
    private static final Map<String,String> STATUS_WORDS = Map.of("LATE","迟到|晚到","EARLY_LEAVE","早退",
        "ABSENT","旷课|缺勤|缺课","EXCUSED","请假","ON_TIME","按时|准时","UNKNOWN","待点名|未点名");
    private static boolean explicitlyNegates(String question,String metric) {
        String words=STATUS_WORDS.get(metric);
        if(words==null||question==null)return false;
        String cleaned=question.replace("有没有","");
        return Pattern.compile("(?:没有|没|未|无|排除|剔除)(?:查到|出现过|出现|发生过|发生|记录到|再|任何)?(?:过)?(?:"+words+")").matcher(cleaned).find();
    }
    private static Plan verifySetMeaning(String operation,List<Step> steps,String question) {
        if(!Set.of("INTERSECT","FIRST_ONLY").contains(operation))return new Plan(operation,List.copyOf(steps));
        if(steps.size()!=2||steps.stream().anyMatch(s->!s.tool().equals("ATTENDANCE")))throw invalid("交叉名单需要两组考勤条件");
        String first=Objects.toString(steps.get(0).args().get("metric"),"");
        String second=Objects.toString(steps.get(1).args().get("metric"),"");
        boolean noFirst=explicitlyNegates(question,first),noSecond=explicitlyNegates(question,second);
        if(!first.equals(second)&&noFirst&&noSecond)throw invalid("两项都是否定条件，需要说明作为起点的完整名单");
        if(!first.equals(second)&&noFirst!=noSecond) {
            // Both database predicates must represent observed events. The excluded set belongs on the right.
            return new Plan("FIRST_ONLY",noFirst?List.of(steps.get(1),steps.get(0)):List.copyOf(steps));
        }
        if(first.equals(second)&&noFirst&&"INTERSECT".equals(operation))
            throw invalid("出现明确排除条件，不能求交集。请按原文确定两个时期的先后，使用FIRST_ONLY，或澄清范围");
        return new Plan(operation,List.copyOf(steps));
    }
    private static int inheritedIndex(Map<String,Object> fields,int position,int size,List<Map<String,Object>> history,String question) {
        if(history.isEmpty()||!question.matches("(?s).*(?:照旧|沿用|保留原来|范围不变|日期不变|原来两段|同样的比较|第[一二三四1-4](?:项|条)).*"))return 0;
        var ordinal=Pattern.compile("第([一二三四1-4])(?:项|条)").matcher(question);
        if(size==1&&ordinal.find())return AttendanceAbsenceIntent.number(ordinal.group(1));
        if(size==1&&history.size()==1)return 1;
        if(size!=history.size())throw invalid("请逐项用prior标明沿用哪组条件");
        if(fields.get("time") instanceof Map<?,?> time && "RANGE".equals(time.get("mode"))){
            int matched=0;
            for(int i=0;i<history.size();i++)if(history.get(i).get("time") instanceof Map<?,?> old &&
                    Objects.equals(time.get("from"),old.get("from"))&&Objects.equals(time.get("to"),old.get("to"))){
                if(matched!=0)return position+1;
                matched=i+1;
            }
            if(matched!=0)return matched;
        }
        return position+1;
    }

    static List<Map<String,Object>> validateHistory(List<Map<String,Object>> raw) {
        if(raw==null||raw.isEmpty())return List.of();
        if(raw.size()>MAX_READS)throw new ResponseStatusException(BAD_REQUEST,"上次查询条件过多");
        for(var m:raw) {
            if(m==null||!(m.get("tool") instanceof String t)||!ALLOWED.containsKey(t)||m.size()>18)throw new ResponseStatusException(BAD_REQUEST,"无效的上次查询条件");
            for(var entry:m.entrySet()) {
                if(!entry.getKey().equals("tool")&&!ALLOWED.get(t).contains(entry.getKey())||!small(entry.getValue(),0))throw new ResponseStatusException(BAD_REQUEST,"无效的上次查询参数");
            }
        }
        return List.copyOf(raw);
    }
    private static boolean small(Object v,int depth) {
        if(v==null||v instanceof Boolean||v instanceof Number)return true;
        if(v instanceof String s)return s.length()<=500;
        if(depth>=2)return false;
        if(v instanceof Map<?,?> m)return m.size()<=8&&m.entrySet().stream().allMatch(e->e.getKey() instanceof String k&&k.length()<40&&small(e.getValue(),depth+1));
        return v instanceof List<?> l&&l.size()<=8&&l.stream().allMatch(x->small(x,depth+1));
    }
    private static Map<String,Object> fields(Map<?,?> m) {
        var fields=new LinkedHashMap<String,Object>();
        m.forEach((key,value)->{if(!(key instanceof String k)||!small(value,0))throw invalid("查询参数过长或格式错误");fields.put(k,value);});
        return fields;
    }
    static List<Map<String,Object>> describe(List<Map<String,Object>> history) {
        var result=new ArrayList<Map<String,Object>>();int index=0;
        for(var item:history) {
            var summary=new LinkedHashMap<String,Object>();summary.put("index",++index);
            for(String key:List.of("tool","view","metric","grouping","records","selection","detail","period","from","to","time","extraHours","numerator","denominator","inclusive","nextLesson")) {
                Object value=item.get(key);
                // Only enums, numeric conditions and dates are shared, never prior names, titles or questions.
                if(value instanceof String word && (word.matches("[A-Z_]{1,25}")||word.matches("\\d{4}-\\d{2}-\\d{2}")) || value instanceof Number || value instanceof Boolean)summary.put(key,value);
                if(key.equals("time")&&value instanceof Map<?,?> time) {
                    var dates=new LinkedHashMap<String,String>();
                    for(String field:List.of("mode","from","to")) if(time.get(field) instanceof String word && (word.matches("[A-Z_]{1,15}")||word.matches("\\d{4}-\\d{2}-\\d{2}"))) dates.put(field,word);
                    summary.put(key,dates);
                }
            }
            for(String key:List.of("student","teacher","course","className","topic","text"))if(item.get(key) instanceof String word&&!word.isBlank())summary.put(key,"$PREVIOUS");
            result.add(summary);
        }
        return result;
    }
    static String word(Map<String,Object> fields,String key,String fallback,int max) {
        Object obj=fields.get(key);if(obj==null)return fallback;
        if(!(obj instanceof String text)||text.length()>max||text.indexOf(0)>=0)throw invalid(key+"格式无效");return text.strip();
    }
    static int integer(Object value,int min,int max,String key) {
        try {if(value instanceof Number n){int v=new BigDecimal(n.toString()).intValueExact();if(v>=min&&v<=max)return v;}}
        catch(ArithmeticException|NumberFormatException ignored){}
        throw invalid(key+"超出查询范围");
    }
    static LocalDate date(Map<String,Object> fields,String key,LocalDate fallback) {
        String raw=word(fields,key,"",10);if(raw.isEmpty())return fallback;
        try {var d=LocalDate.parse(raw);if(d.getYear()>=2000&&d.getYear()<=2100)return d;}catch(java.time.DateTimeException ignored){}
        throw invalid(key+"须为有效日期");
    }
    static String publicClause(String question,String topic) {
        String wanted=compact(topic);
        if(wanted.isEmpty())return "";
        String match="";int highest=0;
        for(String fragment:question.split("[，,；;。！？!?]|顺便|另外|以及|并且|同时|(?<=课)和|和(?=图书馆|校历|寒假|暑假|学校|校内)|还有(?=图书馆|校历)")) {
            String literal=fragment.strip();
            if(literal.isEmpty()||literal.length()>180||literal.matches(".*(?:学号|姓名|密码|身份证|我(?:的|班|负责)|我明|我今|旷课|迟到|请假审批|[0-9]{7,}).*"))continue;
            String v=compact(literal);int length=0;
            for(int n=Math.min(wanted.length(),v.length());n>=2 && length==0;n--)
                for(int at=0;at+n<=wanted.length();at++)if(v.contains(wanted.substring(at,at+n))){length=n;break;}
            if(length>highest){match=literal;highest=length;}else if(length==highest&&!match.equals(literal))match="";
        }
        return highest>=3||highest==wanted.length()&&highest>=2?match:"";
    }
    static String clarifyingQuestion(String message) {
        if(message.matches(".*(?:课时|学时|单位).*"))return "你想按上课次数还是课时计算？";
        if(message.matches(".*(?:日期|时间|学期|哪周).*"))return "想查哪段时间？可以说本周、上周或具体日期。";
        if(message.matches(".*(?:比较|对比|两项).*"))return "想比较哪两项，按人数、次数还是课时计算？";
        if(message.matches(".*(?:班级|哪班).*"))return "你指哪个班级？可以给出班级全名。";
        if(message.matches(".*(?:课程|课名).*"))return "你指哪门课？可以给出课程名称。";
        return null;
    }
    static String compact(String s){return Normalizer.normalize(s,Normalizer.Form.NFKC).replaceAll("\\s+","");}
    static ResponseStatusException invalid(String message){return new ResponseStatusException(BAD_GATEWAY,message);}
    static String answer(String operation,List<Result> parts) {
        var sections=new ArrayList<String>();
        for(int i=0;i<parts.size();i++) {
            Result part=parts.get(i);
            sections.add((parts.size()==1?"":(i+1)+". ")+part.heading()+"\n"+part.text());
        }
        if("COMPARE".equals(operation)){
            var a=parts.get(0).scalar();var b=parts.get(1).scalar();
            if(a==null||b==null||!a.unit().equals(b.unit()))sections.add(0,"这两项的数据或统计单位不足以计算差值，下面列出各自的结果。");
            else {
                var difference=a.value().subtract(b.value());
                String unit=a.unit().equals("%")?"个百分点":a.unit();
                String detail=difference.signum()==0?"两项相同":("第一项比第二项"+(difference.signum()>0?"多 ":"少 ")+difference.abs().stripTrailingZeros().toPlainString()+" "+unit);
                sections.add(0,detail+"。");
            }
        }
        return String.join("\n\n",sections);
    }
}


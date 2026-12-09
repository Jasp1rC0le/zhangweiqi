package com.campusai.timetable;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.awt.image.BufferedImage;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import static com.campusai.timetable.LocalOcrEngine.*;

/** Geometry and transcription for the supplied seven-day, numbered-period school screenshot. */
public class SchoolTimetableImageParser {
    public record Header(double left,double columnWidth,double weekdayY,String semester,Integer week,List<Integer> years,List<String> dates,boolean ambiguous){}
    public record Grid(double top,double periodHeight,int maxPeriod){}
    public record Card(int weekday,Region region,Integer startPeriod,Integer endPeriod){}
    public record Row(String name,Integer weekday,String startTime,String endTime,Integer startPeriod,Integer endPeriod,List<Integer> weeks,String room,String teacher,String reviewNote){}
    public record Parsed(String semester,String firstMonday,Integer week,String weekMonday,List<Row> rows,List<String> warnings){}
    private static final Pattern SEMESTER=Pattern.compile("(20\\d{2})[-–—~](20\\d{2})学年第?([12])学期");
    private static final Pattern WEEK=Pattern.compile("第(\\d{1,2})周");
    private static final Pattern ROOM=Pattern.compile("教学楼|教学馆|工业中心|综合楼|实验楼|体育馆|实验室|机房|教室|操场|[（(]?[A-Z]\\d?座|[A-Z]\\d?[-—]\\d{2,4}");
    private static final Pattern SPORTS_ROOM_LINE=Pattern.compile("(?:羽毛球|篮球|排球|足球|网球|乒乓球|匹克球|田径|游泳)(?:场|馆|池)(?:[一二三四五六七八九十\\d]+号?)?");
    public Header header(BufferedImage image,List<Line> lines){
        List<Line> weekdays=weekdayAnchors(lines).stream().filter(l->l.width()<image.getWidth()*.2).toList();
        Line[] selected=null;
        for(Line anchor:weekdays){
            Line[] group=new Line[7];
            for(Line l:weekdays)if(Math.abs(l.centerY()-anchor.centerY())<Math.max(15,image.getHeight()*.012)){
                int n=weekday(l.text())-1;if(group[n]==null||l.confidence()>group[n].confidence())group[n]=l;
            }
            if(Arrays.stream(group).allMatch(Objects::nonNull)){selected=group;break;}
        }
        if(selected==null)throw unsupported();
        var gaps=new ArrayList<Double>();for(int i=1;i<7;i++){double g=selected[i].centerX()-selected[i-1].centerX();if(g<=0)throw unsupported();gaps.add(g);}
        double width=median(gaps),left=selected[0].centerX()-width/2,y=Arrays.stream(selected).mapToDouble(Line::centerY).average().orElseThrow();
        if(width<24||left<-width*.15||left+7*width>image.getWidth()+width*.3||gaps.stream().anyMatch(g->Math.abs(g-width)>width*.22))throw unsupported();
        left=Math.max(0,left);
        String semester=null;List<Integer> years=List.of();Set<Integer> weeks=new TreeSet<>(),starts=new TreeSet<>();Set<String> semesters=new TreeSet<>();
        for(Line line:lines)if(line.centerY()<y){
            String text=compact(line.text());Matcher m=SEMESTER.matcher(text);
            if(m.find()&&Integer.parseInt(m.group(2))==Integer.parseInt(m.group(1))+1){semesters.add(m.group(1)+"-"+m.group(2)+"学年第"+m.group(3)+"学期");starts.add(Integer.parseInt(m.group(1)));}
            m=WEEK.matcher(text);if(m.find()){int n=Integer.parseInt(m.group(1));if(n>=1&&n<=30)weeks.add(n);}
        }
        List<String> dates=new ArrayList<>(Collections.nCopies(7,""));
        for(Line l:lines){String text=compact(l.text());if(l.centerY()<=y+10||l.centerY()>y+image.getHeight()*.06||!text.matches("\\d{1,2}[-/]\\d{1,2}"))continue;
            int i=(int)Math.floor((l.centerX()-left)/width);if(i>=0&&i<7&&Math.abs(l.centerX()-(left+(i+.5)*width))<width*.45)dates.set(i,text.replace('/','-'));
        }
        if(semesters.size()==1){semester=semesters.iterator().next();int year=starts.iterator().next();years=List.of(year,year+1);}
        return new Header(left,width,y,semester,weeks.size()==1?weeks.iterator().next():null,years,List.copyOf(dates),semesters.size()>1||weeks.size()>1);
    }
    boolean complete(Header h){return h!=null&&!h.ambiguous()&&h.semester()!=null&&h.week()!=null&&resolveMonday(h)!=null;}
    List<Region> headerRecoveryRegions(BufferedImage image,List<Line> facts){
        // Partial weekday observations locate crops only. They never supply a missing
        // weekday/date: the recovery pass must actually read all seven labels again.
        var anchors=weekdayAnchors(facts).stream().filter(l->l.confidence()>=.5&&l.width()<image.getWidth()*.2&&l.centerY()<image.getHeight()*.6).toList();
        List<Line> best=List.of();double left=0,width=0,y=0,height=0;
        for(var anchor:anchors){
            var group=new TreeMap<Integer,Line>();
            for(var line:anchors)if(Math.abs(line.centerY()-anchor.centerY())<Math.max(15,image.getHeight()*.012))
                group.merge(weekday(line.text()),line,(a,b)->a.confidence()>=b.confidence()?a:b);
            if(group.size()<3||group.lastKey()-group.firstKey()<3||group.size()<=best.size())continue;
            var slopes=new ArrayList<Double>();
            for(var a:group.entrySet())for(var b:group.entrySet())if(b.getKey()>a.getKey())slopes.add((b.getValue().centerX()-a.getValue().centerX())/(b.getKey()-a.getKey()));
            double step=median(slopes),edge=median(group.entrySet().stream().map(e->e.getValue().centerX()-(e.getKey()-.5)*step).toList());
            if(step<24||edge<-step*.15||edge+7*step>image.getWidth()+step*.3||group.entrySet().stream().anyMatch(e->Math.abs(e.getValue().centerX()-(edge+(e.getKey()-.5)*step))>step*.15))continue;
            best=List.copyOf(group.values());left=Math.max(0,edge);width=step;y=median(best.stream().map(Line::centerY).toList());height=median(best.stream().map(Line::height).toList());
        }
        if(best.isEmpty())return List.of();
        int top=Math.max(0,(int)Math.floor(y-height/2-5)),bottom=Math.min(image.getHeight(),(int)Math.ceil(y+Math.max(height*3,image.getHeight()*.035)));
        var regions=new ArrayList<Region>();
        for(int day=0;day<7;day++){
            int x=Math.max(0,(int)Math.floor(left+day*width)+1),right=Math.min(image.getWidth(),(int)Math.ceil(left+(day+1)*width)-1);
            if(right-x<16||bottom-top<16)return List.of();regions.add(new Region(x,top,right-x,bottom-top,true));
        }
        return List.copyOf(regions);
    }
    Header recoveredHeader(BufferedImage image,List<Region> regions,List<RegionText> readings,List<Line> prior){
        if(regions.size()!=7||readings.size()!=7)throw unsupported();
        var facts=new ArrayList<Line>();
        for(int i=0;i<7;i++){
            var r=regions.get(i);var reading=readings.get(i);if(reading.index()!=i)throw unsupported();
            for(var l:reading.lines())if(l.confidence()>=.85&&l.height()>=10&&l.x()>=0&&l.y()>=0&&l.x()+l.width()<=r.width()&&l.y()+l.height()<=r.height())
                facts.add(new Line(l.text(),l.confidence(),l.x()+r.x(),l.y()+r.y(),l.width(),l.height()));
        }
        // Original semester/week evidence remains binding, including contradictions.
        return supplement(header(image,facts),prior);
    }
    Header supplement(Header h,List<Line> facts){
        if(h==null||h.ambiguous()||facts==null||facts.isEmpty())return h;
        var semesters=new TreeSet<String>();var weeks=new TreeSet<Integer>();
        if(h.semester()!=null)semesters.add(h.semester());if(h.week()!=null)weeks.add(h.week());
        for(var l:facts)if(l.confidence()>=.60&&l.centerY()<h.weekdayY()){
            var m=SEMESTER.matcher(compact(l.text()));
            if(m.find()&&Integer.parseInt(m.group(2))==Integer.parseInt(m.group(1))+1)semesters.add(m.group(1)+"-"+m.group(2)+"学年第"+m.group(3)+"学期");
            m=WEEK.matcher(compact(l.text()));if(m.find()){int n=Integer.parseInt(m.group(1));if(n>=1&&n<=30)weeks.add(n);}
        }
        String semester=semesters.size()==1?semesters.first():null;
        List<Integer> years=semester==null?List.of():List.of(Integer.parseInt(semester.substring(0,4)),Integer.parseInt(semester.substring(5,9)));
        return new Header(h.left(),h.columnWidth(),h.weekdayY(),semester,weeks.size()==1?weeks.first():null,years,h.dates(),semesters.size()>1||weeks.size()>1);
    }
    Header reconcile(Header first,Header second){
        if(first==null)return second;
        boolean conflict=first.ambiguous()||second.ambiguous()
                ||Math.abs(first.left()-second.left())>first.columnWidth()*.2
                ||Math.abs(first.columnWidth()-second.columnWidth())>first.columnWidth()*.15
                ||Math.abs(first.weekdayY()-second.weekdayY())>first.columnWidth()*.3;
        var semesters=new HashSet<String>();var weeks=new HashSet<Integer>();
        for(var h:List.of(first,second)){if(h.semester()!=null)semesters.add(h.semester());if(h.week()!=null)weeks.add(h.week());}
        conflict|=semesters.size()>1||weeks.size()>1;
        String semester=semesters.size()==1?semesters.iterator().next():null;
        Integer week=weeks.size()==1?weeks.iterator().next():null;
        List<Integer> years=semester==null?List.of():first.semester()!=null?first.years():second.years();
        // Use only a complete, observed seven-date row. Never fill a missing digit
        // from neighboring days, today's date, or the account's existing timetable.
        var rows=new LinkedHashMap<String,List<String>>();
        for(var h:List.of(first,second)){
            var candidate=new Header(first.left(),first.columnWidth(),first.weekdayY(),semester,week,years,h.dates(),conflict);
            String monday=resolveMonday(candidate);if(monday!=null)rows.put(monday,h.dates());
        }
        conflict|=rows.size()>1;
        var dates=rows.size()==1?rows.values().iterator().next():first.dates();
        return new Header(first.left(),first.columnWidth(),first.weekdayY(),semester,week,years,dates,conflict);
    }
    public Region periodStrip(BufferedImage image,Header h){
        int width=(int)Math.floor(h.left()),top=(int)Math.max(0,h.weekdayY()+35),bottom=(int)Math.min(image.getHeight(),image.getHeight()*.91);
        if(width<8||bottom-top<50)throw unsupported();return new Region(0,top,width,bottom-top,false);
    }
    public Grid grid(BufferedImage image,Header h,List<Line> full,List<Line> strip,Region region){
        var numbers=new ArrayList<double[]>();
        for(Line l:full)addPeriod(numbers,l,h);
        for(Line l:strip)addPeriod(numbers,new Line(l.text(),l.confidence(),l.x(),l.y()+region.y(),l.width(),l.height()),h);
        var slopes=new ArrayList<Double>();
        for(var a:numbers)for(var b:numbers)if(b[0]>a[0]&&b[1]>a[1]){double d=(b[1]-a[1])/(b[0]-a[0]);if(d>image.getHeight()/100.0&&d<image.getHeight()/4.0)slopes.add(d);}
        if(slopes.isEmpty())throw unsupported();double step=median(slopes);
        double top=median(numbers.stream().map(n->n[1]-(n[0]-.5)*step).toList());
        var good=numbers.stream().filter(n->Math.abs(n[1]-(top+(n[0]-.5)*step))<step*.22).toList();
        if(good.stream().map(n->n[0]).distinct().count()<3||top<h.weekdayY()+20||top>image.getHeight()*.7)throw unsupported();
        return new Grid(top,step,(int)good.stream().mapToDouble(n->n[0]).max().orElseThrow());
    }
    private void addPeriod(List<double[]> values,Line line,Header h){String s=compact(line.text());if(s.matches("(?:[1-9]|1[0-6])")&&line.x()+line.width()<=h.left()+4&&line.centerY()>h.weekdayY()+35)values.add(new double[]{Integer.parseInt(s),line.centerY()});}
    public List<Card> cards(BufferedImage image,Header h,Grid grid){
        // This school's screenshot has twelve slots, including practice-only 11–12.
        // OCR's last readable number is a lower bound, never a course's bottom edge.
        // Only visible colored boundaries determine courses; clocks are not inferred.
        var result=new ArrayList<Card>();int first=Math.max(0,(int)Math.floor(grid.top())),bottom=Math.min(image.getHeight(),(int)Math.ceil(grid.top()+Math.max(12,grid.maxPeriod())*grid.periodHeight())+2);
        for(int day=0;day<7;day++){
            int x=Math.max(0,(int)Math.round(h.left()+day*h.columnWidth())),right=Math.min(image.getWidth(),(int)Math.round(h.left()+(day+1)*h.columnWidth()));
            int start=-1,last=-1;double[] previous=null;
            for(int y=first;y<=bottom;y++){
                double[] color=y<image.getHeight()?colorRow(image,x,right,y):new double[]{0,0,0,0};boolean strong=color[0]>=.18;
                boolean different=strong&&previous!=null&&distance(previous,color)>55;
                boolean blank=y<image.getHeight()&&color[0]<.015;
                boolean clipped=y==bottom&&!different&&!blank;
                if(start>=0&&(different||blank||y-last>4||y==bottom)){
                    addCard(result,image,day+1,x,right,start,last+1,grid,clipped);start=-1;previous=null;
                }
                if(strong&&y<bottom){if(start<0)start=y;last=y;previous=color;}
            }
        }
        result.sort(Comparator.comparingInt(Card::weekday).thenComparingInt(c->c.region().y()));
        if(result.isEmpty()||result.size()>120)throw unsupported();return List.copyOf(result);
    }
    private void addCard(List<Card> result,BufferedImage image,int day,int left,int right,int top,int bottom,Grid g,boolean clipped){
        if(bottom-top<g.periodHeight()*.55||right-left<16)return;
        // Floating circular navigation buttons occupy only part of a weekday.
        // A real template card has an observed band spanning nearly its whole column.
        boolean wide=false;for(int y=top;y<bottom&&!wide;y++)wide=colorRow(image,left,right,y)[0]>=.78;
        if(!wide)return;
        int start=(int)Math.round((top-g.top())/g.periodHeight())+1,end=(int)Math.round((bottom-g.top())/g.periodHeight());
        boolean aligned=!clipped&&start>=1&&end>=start&&end<=16&&Math.abs(top-(g.top()+(start-1)*g.periodHeight()))<g.periodHeight()*.23&&Math.abs(bottom-(g.top()+end*g.periodHeight()))<g.periodHeight()*.23;
        int y=Math.max(0,top-1),last=Math.min(image.getHeight(),bottom+1);
        result.add(new Card(day,new Region(left,y,right-left,last-y,true),aligned?start:null,aligned?end:null));
    }
    private double[] colorRow(BufferedImage image,int left,int right,int y){
        double count=0,r=0,g=0,b=0;
        for(int x=left;x<right;x++){int rgb=image.getRGB(x,y),red=rgb>>16&255,green=rgb>>8&255,blue=rgb&255;int max=Math.max(red,Math.max(green,blue)),min=Math.min(red,Math.min(green,blue));
            if(max>=120&&(max-min)/(double)Math.max(1,max)>=.12){count++;r+=red;g+=green;b+=blue;}}
        return count==0?new double[]{0,0,0,0}:new double[]{count/Math.max(1,right-left),r/count,g/count,b/count};
    }
    private double distance(double[] a,double[] b){return Math.sqrt(Math.pow(a[1]-b[1],2)+Math.pow(a[2]-b[2],2)+Math.pow(a[3]-b[3],2));}
    public Parsed finish(Header h,List<Card> cards,List<RegionText> results){
        if(results.size()!=cards.size())throw unsupported();var rows=new ArrayList<Row>();var warnings=new ArrayList<String>();
        for(int i=0;i<cards.size();i++){
            Card c=cards.get(i);RegionText recognized=results.get(i);if(recognized.index()!=i)throw unsupported();
            String source=recognized.joined();if(source==null||source.isBlank())source=recognized.lines().stream().sorted(Comparator.comparingDouble(Line::y).thenComparingDouble(Line::x)).map(Line::text).reduce((a,b)->a+" "+b).orElse("");
            String text=normalize(source),teacher="";Matcher tm=Pattern.compile("(?:任课教师|授课教师|教师)[:：]([^,，;；]{1,30})").matcher(text);
            if(tm.find()){teacher=tm.group(1).trim();text=text.substring(0,tm.start()).trim();}
            Matcher room=ROOM.matcher(text);int split=room.find()?room.start():-1;
            // The location prefix can include 综合/公共 before 教学楼.
            if(split>=2&&(text.substring(split-2,split).equals("公共")||text.substring(split-2,split).equals("综合")))split-=2;
            String name=split<0?text:text.substring(0,split),place=split<0?"":text.substring(split);
            if(teacher.isEmpty()&&recognized.title()!=null&&recognized.room()!=null){name=normalize(recognized.title());place=normalize(recognized.room());}
            else if(split<0&&teacher.isEmpty()&&recognized.lines()!=null&&recognized.lines().size()>1){
                var last=Collections.max(recognized.lines(),Comparator.comparingDouble(Line::centerY));
                String venue=normalize(last.text());
                if(SPORTS_ROOM_LINE.matcher(venue).matches()&&text.endsWith(venue)&&text.length()>venue.length()){
                    name=text.substring(0,text.length()-venue.length()).stripTrailing();
                    place=venue;
                }
            }
            String note="";if(name.isBlank())note="课程名称需补充";
            if(Boolean.FALSE.equals(recognized.reliable()))note="课程文字未读清";
            else if(name.matches(".*[川W|]+(?:[（(].*)?$"))note="名称中的符号需对照原图核对";
            if(c.startPeriod()==null||c.endPeriod()==null)note=note.isEmpty()?"节次边界需核对":note+"；节次边界需核对";
            if(!note.isEmpty())warnings.add("第"+(i+1)+"行："+note);
            rows.add(new Row(limit(name,100),c.weekday(),null,null,c.startPeriod(),c.endPeriod(),h.week()==null?List.of():List.of(h.week()),limit(place,100),limit(teacher,100),note));
        }
        String weekMonday=resolveMonday(h),first=null;
        if(weekMonday!=null&&h.week()!=null){var value=LocalDate.parse(weekMonday).minusWeeks(h.week()-1L);if(value.getYear()>=2000&&value.getYear()<=2100)first=value.toString();}
        if(h.week()==null)warnings.add("截图周次未读清，请补充；未猜整学期周次");
        else warnings.add("只识别截图明确的第"+h.week()+"周，未补其他周");
        if(first==null)warnings.add("开学第一周日期需按校历确认");
        if(rows.stream().allMatch(r->r.teacher().isEmpty()))warnings.add("截图没有明确教师姓名，未填充教师或绑定账号");
        return new Parsed(h.semester(),first,h.week(),weekMonday,List.copyOf(rows),List.copyOf(warnings.stream().limit(20).toList()));
    }
    private String resolveMonday(Header h){
        if(h.ambiguous())return null;
        if(h.dates().stream().anyMatch(String::isEmpty))return null;var matches=new ArrayList<LocalDate>();
        for(int year:h.years())try{
            String[] p=h.dates().get(0).split("-");LocalDate monday=LocalDate.of(year,Integer.parseInt(p[0]),Integer.parseInt(p[1]));if(monday.getDayOfWeek()!=DayOfWeek.MONDAY)continue;
            boolean valid=true;for(int i=0;i<7;i++){var date=monday.plusDays(i);String[] d=h.dates().get(i).split("-");if(date.getMonthValue()!=Integer.parseInt(d[0])||date.getDayOfMonth()!=Integer.parseInt(d[1]))valid=false;}
            if(valid)matches.add(monday);
        }catch(RuntimeException ignored){}
        return matches.size()==1?matches.get(0).toString():null;
    }
    private static int weekday(String text){return switch(compact(text)){case"周一"->1;case"周二"->2;case"周三"->3;case"周四"->4;case"周五"->5;case"周六"->6;case"周日","周天"->7;default->0;};}
    static List<Line> weekdayAnchors(List<Line> lines){
        var result=new ArrayList<Line>();
        for(var first:lines){
            if(weekday(first.text())>0)result.add(first);
            if(!compact(first.text()).equals("周"))continue;
            for(var next:lines){
                if(weekday("周"+compact(next.text()))==0)continue;
                double gap=next.x()-first.x()-first.width(),height=Math.max(first.height(),next.height());
                if(gap<0||gap>Math.max(8,first.width()*1.2)||Math.abs(first.centerY()-next.centerY())>height*.5)continue;
                double top=Math.min(first.y(),next.y()),bottom=Math.max(first.y()+first.height(),next.y()+next.height());
                result.add(new Line("周"+compact(next.text()),Math.min(first.confidence(),next.confidence()),first.x(),top,next.x()+next.width()-first.x(),bottom-top));
            }
        }
        return List.copyOf(result);
    }
    private static String compact(String value){return Normalizer.normalize(value==null?"":value,Normalizer.Form.NFKC).replaceAll("\\s+","");}
    private static String normalize(String value){return Normalizer.normalize(value==null?"":value,Normalizer.Form.NFKC).replaceAll("[\\p{Cntrl}]","").replaceAll("\\s+(?=\\p{IsHan})|(?<=\\p{IsHan})\\s+","").replaceAll("\\s*([-()])\\s*","$1").trim();}
    private static String limit(String value,int max){return value.length()>max?value.substring(0,max):value;}
    private static double median(List<Double> values){if(values.isEmpty())throw unsupported();var list=values.stream().sorted().toList();return list.size()%2==1?list.get(list.size()/2):(list.get(list.size()/2-1)+list.get(list.size()/2))/2;}
    private static ResponseStatusException unsupported(){return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"未能完整读取此课表版式，请上传包含周一至周日、日期和节次的清晰截图");}
}

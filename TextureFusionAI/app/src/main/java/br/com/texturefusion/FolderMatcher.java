package br.com.texturefusion;
import java.io.*;
import java.util.*;
import java.text.Normalizer;

/** Exact, case-insensitive name matching. No guessed index or fuzzy substitutions. */
final class FolderMatcher {
  static final class Source {
    final String file,location,logical; int w,h; String error;
    Source(String file,String location,String logical){this.file=file;this.location=location;this.logical=logical;}
  }
  static final class Match {
    final TextureDb.Entry entry; final Source source; String status; int scale=1;
    Match(TextureDb.Entry e,Source s,String status){entry=e;source=s;this.status=status;}
    boolean ready(){return "PRONTO".equals(status);}
  }
  static final class Plan {
    final ArrayList<Match> records=new ArrayList<>(),unused=new ArrayList<>();
    int pngCount; String scanMethod="";
    List<Match> ready(){ArrayList<Match> list=new ArrayList<>();for(Match m:records)if(m.ready())list.add(m);return list;}
    int countReady(){int n=0;for(Match m:records)if(m.ready())n++;return n;}
  }
  static String normal(String name){return Normalizer.normalize(name==null?"":name.trim(),Normalizer.Form.NFC).toLowerCase(Locale.ROOT);}
  static String stem(String file){return file.toLowerCase(Locale.ROOT).endsWith(".png")?file.substring(0,file.length()-4):file;}
  static String logical(Source s){return normal(s.logical==null?stem(s.file):s.logical);}
  static Plan match(List<TextureDb.Entry> entries,List<Source> files){
    Plan p=new Plan();p.pngCount=files.size();
    Map<String,ArrayList<TextureDb.Entry>> targets=new HashMap<>();
    Map<String,ArrayList<Source>> sources=new HashMap<>();
    for(TextureDb.Entry e:entries)targets.computeIfAbsent(normal(e.name),k->new ArrayList<>()).add(e);
    for(Source s:files)sources.computeIfAbsent(logical(s),k->new ArrayList<>()).add(s);
    Set<Source> used=Collections.newSetFromMap(new IdentityHashMap<Source,Boolean>());
    for(TextureDb.Entry e:entries){
      String key=normal(e.name);List<TextureDb.Entry> t=targets.get(key);List<Source> s=sources.get(key);
      if(!e.editable())p.records.add(new Match(e,null,"FORMATO NÃO SUPORTADO"));
      else if(s==null)p.records.add(new Match(e,null,"SEM PNG CORRESPONDENTE"));
      else if(t.size()!=1||s.size()!=1)p.records.add(new Match(e,null,"NOME AMBÍGUO"));
      else {Source src=s.get(0);p.records.add(new Match(e,src,"PRONTO"));used.add(src);}
    }
    for(Source s:files)if(!used.contains(s)){
      List<TextureDb.Entry> t=targets.get(logical(s));List<Source> ss=sources.get(logical(s));
      String reason=t==null?"PNG SEM TEXTURA NO BANCO":t.size()!=1||ss.size()!=1?"PNG COM NOME AMBÍGUO":"TEXTURA NÃO SUPORTADA";
      p.unused.add(new Match(null,s,reason));
    }
    return p;
  }
  static boolean compatible(Match m){return m.source.w>0&&m.source.h>0&&(long)m.entry.width*m.source.h==(long)m.entry.height*m.source.w;}
  static int scale(Match m,boolean keepHD){
    if(!keepHD||!compatible(m))return 1;
    int a=m.source.w/m.entry.width,b=m.source.h/m.entry.height;
    return a==b&&a>=1&&(a&(a-1))==0&&m.entry.width*a==m.source.w&&m.entry.height*a==m.source.h&&m.source.w<=4096&&m.source.h<=4096?a:1;
  }
  static long estimate(Plan p,boolean hd){
    long n=0;for(Match m:p.records){TextureDb.Entry e=m.entry;if(!m.ready()){n+=e.end-e.offset;continue;}
      int f=scale(m,hd),w=e.width*f,h=e.height*f;n+=16;
      while(true){n+=TextureDb.bytes(w,h,e.block);if(w==1&&h==1)break;w=Math.max(1,w/2);h=Math.max(1,h/2);}
    }return n;
  }
  // RFC4180-style rows; own export CSV is "indice,nome,arquivo,largura,altura,status".
  static Map<String,String> readIndex(InputStream in)throws IOException{
    if(in==null)return Collections.emptyMap();
    LinkedHashMap<String,String> aliases=new LinkedHashMap<>();Set<String> conflicts=new HashSet<>();
    try(BufferedReader reader=new BufferedReader(new InputStreamReader(in,"UTF-8"))){
      String line=reader.readLine();if(line==null)return aliases;List<String> h=parse(line);
      if(h.size()<6||!h.get(1).equalsIgnoreCase("nome")||!h.get(2).equalsIgnoreCase("arquivo"))return aliases;
      int count=0;while((line=reader.readLine())!=null){if(++count>100000)throw new IOException("Índice CSV grande demais");List<String> r=parse(line);
        if(r.size()<6||!"OK".equalsIgnoreCase(r.get(5))||r.get(2).isEmpty()||r.get(1).isEmpty())continue;
        String k=normal(r.get(2));if(aliases.containsKey(k)&&!aliases.get(k).equals(r.get(1)))conflicts.add(k);else aliases.put(k,r.get(1));}
    }
    for(String x:conflicts)aliases.put(x,"");return aliases;
  }
  static List<String> parse(String line){
    ArrayList<String> f=new ArrayList<>();StringBuilder s=new StringBuilder();boolean quote=false;
    for(int i=0;i<line.length();i++){char c=line.charAt(i);if(c=='"'){if(quote&&i+1<line.length()&&line.charAt(i+1)=='"'){s.append('"');i++;}else quote=!quote;}else if(c==','&&!quote){f.add(s.toString());s.setLength(0);}else s.append(c);}
    f.add(s.toString());return f;
  }
  static String report(Plan p,Set<Integer> applied,Map<Integer,String> failures,boolean finalReport){
    StringBuilder sb=new StringBuilder("indice,textura,png,original,resolucao_saida,status\r\n");
    for(Match m:p.records){TextureDb.Entry e=m.entry;String status=m.status;
      if(m.ready()&&finalReport)status=applied.contains(e.index)?"SUBSTITUÍDA":failures.containsKey(e.index)?"FALHA: "+failures.get(e.index):"NÃO APLICADA";
      int outScale=finalReport&&!applied.contains(e.index)?1:m.scale;
      sb.append(e.index).append(',').append(PngWriter.csv(e.name)).append(',').append(PngWriter.csv(m.source==null?"":m.source.file)).append(',')
        .append(PngWriter.csv(e.width+"x"+e.height)).append(',').append(PngWriter.csv((e.width*outScale)+"x"+(e.height*outScale))).append(',').append(PngWriter.csv(status)).append("\r\n");
    }
    for(Match m:p.unused)sb.append(',').append(PngWriter.csv(m.source.logical==null?stem(m.source.file):m.source.logical)).append(',').append(PngWriter.csv(m.source.file)).append(",,,").append(PngWriter.csv(m.status)).append("\r\n");
    return sb.toString();
  }
}

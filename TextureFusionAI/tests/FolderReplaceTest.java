package br.com.texturefusion;
import java.io.*;import java.util.*;import javax.imageio.ImageIO;import java.awt.image.BufferedImage;
public class FolderReplaceTest {
 static TextureDb.Entry entry(int n,String name){TextureDb.Entry e=new TextureDb.Entry();e.index=n;e.name=name;e.block=8;e.width=e.height=64;return e;}
 static FolderMatcher.Source png(String n,String logical){FolderMatcher.Source s=new FolderMatcher.Source(n,n,logical);s.w=s.h=64;return s;}
 static TextureDb.Edit imageEdit(File file,int scale,boolean alpha){return new TextureDb.Edit(){
   int[] p;int sw,sh;
   public int scale(){return scale;}
   public boolean replaceAlpha(){return alpha;}
   public int[] apply(TextureDb.Entry e,int[] orig,int w,int h)throws IOException{
     if(p==null){BufferedImage im=ImageIO.read(file);if(im==null)throw new IOException("invalid PNG");sw=im.getWidth();sh=im.getHeight();p=im.getRGB(0,0,sw,sh,null,0,sw);}
     return sw==w&&sh==h?p.clone():Enhance.resize(p,sw,sh,w,h);
   }
   public void release(){p=null;}
 };}
 public static void main(String[] args)throws Exception{
  FolderMatcher.Plan sample=FolderMatcher.match(Arrays.asList(entry(1,"wall"),entry(2,"duplicate"),entry(3,"DUPLICATE"),entry(4,"car"),entry(5,"no")),
    Arrays.asList(png("WALL.PNG",null),png("duplicate.png",null),png("car_a.png","car"),png("CAR.png",null),png("unknown.png",null)));
  if(sample.countReady()!=1||sample.unused.size()!=4)throw new AssertionError("ambiguity and case");
  String csv="indice,nome,arquivo,largura,altura,status\r\n1,\"wall original\",\"wall__001.png\",64,64,\"OK\"\r\n";
  if(!"wall original".equals(FolderMatcher.readIndex(new ByteArrayInputStream(csv.getBytes("UTF-8"))).get("wall__001.png")))throw new AssertionError("index");
  File dat=new File(args[0]),toc=new File(args[1]),txt=new File(args[2]),od=new File(args[3]),ot=new File(args[4]),ox=new File(args[5]),dir=new File("testout/replace_png");dir.mkdirs();
  try(TextureDb db=new TextureDb(dat,toc,txt)){
   db.validateAll(null);ArrayList<FolderMatcher.Source> files=new ArrayList<>();HashMap<String,File> local=new HashMap<>();
   Set<String> candidates=new HashSet<>(Arrays.asList("rest_wall4","road_blank256hv","ambulan92decal128"));
   for(TextureDb.Entry e:db.entries)if(candidates.contains(e.name.toLowerCase(Locale.ROOT))&&e.editable()){
     int sc=e.block==16?2:1,w=e.width*sc,h=e.height*sc;int[] p=Enhance.resize(db.preview(e),e.width,e.height,w,h);
     for(int i=0;i<p.length;i++)p[i]=(p[i]&0xff000000)|((p[i]^0x005a9e5e)&0xffffff);
     String n=e.name+".png";File png=new File(dir,n);try(OutputStream o=new FileOutputStream(png)){PngWriter.write(o,p,w,h);}
     FolderMatcher.Source src=new FolderMatcher.Source(n,png.getAbsolutePath(),null);src.w=w;src.h=h;files.add(src);local.put(n,png);
   }
   files.add(png("missing-no-match.png",null));
   FolderMatcher.Plan plan=FolderMatcher.match(db.entries,files);if(plan.countReady()!=3||plan.unused.size()!=1)throw new AssertionError("actual match "+plan.countReady()+" unused "+plan.unused.size());
   LinkedHashMap<Integer,TextureDb.Edit> edits=new LinkedHashMap<>();Map<Integer,int[]> previews=new HashMap<>();int failIndex=-1;
   for(FolderMatcher.Match m:plan.ready()){m.scale=FolderMatcher.scale(m,true);if(m.entry.name.equalsIgnoreCase("rest_wall4")){failIndex=m.entry.index;edits.put(m.entry.index,(e,p,w,h)->{throw new IOException("simulated bad PNG");});}else{
     TextureDb.Edit edit=imageEdit(local.get(m.source.file),m.scale,true);edits.put(m.entry.index,edit);TextureDb.Thumb preview=db.previewEdited(m.entry,edit);previews.put(m.entry.index,preview.pixels);
   }}
   Map<Integer,String> failures=new HashMap<>();int n=db.export(od,ot,edits,null,failures);
   if(n!=2||failures.size()!=1||!failures.containsKey(failIndex))throw new AssertionError("actual counts");
   Set<Integer> applied=new HashSet<>(edits.keySet());applied.removeAll(failures.keySet());Map<Integer,TextureDb.Edit> success=new HashMap<>(edits);success.keySet().retainAll(applied);db.exportTxt(txt,ox,success);
   String report=FolderMatcher.report(plan,applied,failures,true);if(!report.contains("SUBSTITUÍDA")||!report.contains("simulated bad PNG")||!report.contains("PNG SEM TEXTURA"))throw new AssertionError("report");
   int same=0;
   try(TextureDb v=new TextureDb(od,ot,ox);RandomAccessFile a=new RandomAccessFile(dat,"r");RandomAccessFile b=new RandomAccessFile(od,"r")){
     if(v.validateAll(null)!=10695)throw new AssertionError("validate");
     for(int i=0;i<db.entries.size();i++){TextureDb.Entry e=db.entries.get(i),q=v.entries.get(i);
       if(!applied.contains(e.index)){int len=e.end-e.offset;if(len!=q.end-q.offset)throw new AssertionError("len");byte[] x=new byte[len],y=new byte[len];a.seek(e.offset);a.readFully(x);b.seek(q.offset);b.readFully(y);if(!Arrays.equals(x,y))throw new AssertionError("untouched");same++;}
       else{int scale=edits.get(e.index).scale();if(q.width!=e.width*scale||q.height!=e.height*scale||!Arrays.equals(v.preview(q),previews.get(e.index)))throw new AssertionError("preview matches export");}
     }
   }
   System.out.println("PASS: actual records="+db.entries.size()+" matched="+plan.countReady()+" replaced="+n+" failed="+failures.size()+" unchanged="+same+" unmatched PNG="+plan.unused.size()+" exact before/after preview");
  }
 }
}

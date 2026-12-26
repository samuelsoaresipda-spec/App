package br.com.texturefusion;
import java.io.*;import java.util.*;
public class HdTest {
 public static void main(String[] args)throws Exception{
  File dat=new File(args[0]),toc=new File(args[1]),txt=new File(args[2]),od=new File(args[3]),ot=new File(args[4]),ox=new File(args[5]);
  Map<Integer,TextureDb.Edit> edits=new LinkedHashMap<>();
  try(TextureDb db=new TextureDb(dat,toc,txt)){
    int valid=db.validateAll(null);System.out.println("valid="+valid);
    for(TextureDb.Entry e:db.entries){
      if(!e.editable())continue;TextureDb.Thumb t=db.thumbnail(e);if(t.pixels.length!=t.w*t.h)throw new AssertionError("thumb");
      String n=e.name.toLowerCase(Locale.ROOT);int f=n.equals("road_blank256hv")?2:n.equals("ambulan92decal128")?4:n.equals("rest_wall4")?2:1;
      if(f>1){edits.put(e.index,new TextureDb.Edit(){public int scale(){return f;}public int[] apply(TextureDb.Entry e,int[] p,int w,int h){return Enhance.process(p,w,h,new Enhance.Settings(-5,1.02f,1,.2f,0));}});
       if(n.equals("rest_wall4")){try(DataOutputStream o=new DataOutputStream(new FileOutputStream("testout/model-input.argb"))){o.writeInt(e.width);o.writeInt(e.height);for(int px:db.preview(e))o.writeInt(px);}}
       System.out.println("HD "+e.name+" "+e.width+"×"+e.height+" -> "+e.width*f+"×"+e.height*f);
      }
    }
    db.export(od,ot,edits,null);db.exportTxt(txt,ox,edits);
    int same=0,changed=0;
    try(TextureDb v=new TextureDb(od,ot,ox);RandomAccessFile a=new RandomAccessFile(dat,"r");RandomAccessFile b=new RandomAccessFile(od,"r")){
      int ok=v.validateAll(null);if(ok!=valid)throw new AssertionError("valid count "+ok);
      for(int i=0;i<db.entries.size();i++){TextureDb.Entry e=db.entries.get(i),q=v.entries.get(i);
        if(e.id!=q.id||e.flags!=q.flags)throw new AssertionError("header");
        if(!edits.containsKey(e.index)){int len=e.end-e.offset;if(len!=q.end-q.offset)throw new AssertionError("len");byte[] x=new byte[len],y=new byte[len];a.seek(e.offset);a.readFully(x);b.seek(q.offset);b.readFully(y);if(!Arrays.equals(x,y))throw new AssertionError("untouched");same++;}
        else{int f=edits.get(e.index).scale();if(q.width!=e.width*f||q.height!=e.height*f)throw new AssertionError("resolution");int[] px=v.preview(q);if(px.length!=q.width*q.height)throw new AssertionError("pixels");changed++;}
      }
    }
    System.out.println("PASS HD changed="+changed+" unchanged="+same);
  }
 }
}

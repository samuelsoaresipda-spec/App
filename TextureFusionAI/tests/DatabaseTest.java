package br.com.texturefusion;
import java.io.*;
import java.util.*;
public class DatabaseTest {
 public static void main(String[] args)throws Exception{
  File dat=new File(args[0]),toc=new File(args[1]),txt=new File(args[2]),od=new File(args[3]),ot=new File(args[4]);
  Map<Integer,TextureDb.Edit> edits=new LinkedHashMap<>();
  try(TextureDb db=new TextureDb(dat,toc,txt)){
   int ok=0,failed=0;int bc1=0,bc3=0;
   ok=db.validateAll(null);System.out.println("unique="+db.entries.size()+" valid="+ok+" unsupported/invalid="+(db.entries.size()-ok));
   Set<String> target=new HashSet<>(Arrays.asList("road_blank256hv","rest_wall4","ambulan92decal128","ambulan92wheel","ambulan92interior128","remap_copcar","remap_copcarla","infernus92interior128","newpolice_sa","vehiclelights"));
   for(TextureDb.Entry e:db.entries){if(e.editable()&&target.contains(e.name.toLowerCase(Locale.ROOT))){
      db.preview(e);edits.put(e.index,(entry,p,w,h)->Enhance.process(p,w,h,new Enhance.Settings(-24,1.15f,1.05f,.4f,.45f)));System.out.println("editing "+e.name+" "+e.index+" "+e.block);
   }}
   int changed=db.export(od,ot,edits,null);
   try(TextureDb verify=new TextureDb(od,ot,txt);RandomAccessFile a=new RandomAccessFile(dat,"r");RandomAccessFile b=new RandomAccessFile(od,"r")){
    int untouched=0,edited=0;for(int i=0;i<db.entries.size();i++){TextureDb.Entry e=db.entries.get(i),v=verify.entries.get(i);if(e.id!=v.id||e.width!=v.width||e.height!=v.height||e.flags!=v.flags)throw new AssertionError("header changed");
      if(!edits.containsKey(e.index)){int len=e.end-e.offset;if(len!=v.end-v.offset)throw new AssertionError("length");byte[] x=new byte[len],y=new byte[len];a.seek(e.offset);a.readFully(x);b.seek(v.offset);b.readFully(y);if(!Arrays.equals(x,y))throw new AssertionError("untouched "+e.name);untouched++;}
      else{int[] x=db.preview(e),y=verify.preview(v);if(Arrays.equals(x,y))System.out.println("Quantization kept pixels: "+e.name);for(int j=0;j<x.length;j++)if((x[j]>>>24)!=(y[j]>>>24))throw new AssertionError("alpha changed");edited++;}
    }System.out.println("PASS edited="+edited+" unchanged byte-identical="+untouched+" output count="+changed);
   }
  }
 }
}

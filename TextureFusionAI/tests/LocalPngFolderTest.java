package br.com.texturefusion;
import java.io.*;import java.util.*;
public class LocalPngFolderTest {
 public static void main(String[] args)throws Exception{
  File dir=new File(args[3]);dir.mkdirs();
  String[] names={"2hospital3sfwlod","2hospital4sfw","2hospital5sfw","2hospital6sfw","2hospital7sfw","2laneverge","2lanewhiteline","2winsmel_law","3winstone_law","24hoursign1_256"};
  HashSet<String> wanted=new HashSet<>(Arrays.asList(names));
  try(TextureDb db=new TextureDb(new File(args[0]),new File(args[1]),new File(args[2]))){
   db.validateAll(null);int found=0;
   for(TextureDb.Entry e:db.entries)if(wanted.contains(e.name.toLowerCase(Locale.ROOT))&&e.editable()){
    File p=new File(dir,e.name+".png");try(OutputStream o=new FileOutputStream(p)){PngWriter.write(o,db.preview(e),e.width,e.height);}found++;
   }
   if(found!=names.length)throw new AssertionError("Screenshot names found: "+found);
   // Extra files emulate mixed MIME/index conditions. The filesystem scan ignores MIME and ignores subfolders.
   new File(dir,"ignored.png").mkdir();new File(dir,"notes.txt").createNewFile();
   LocalPngFolder.Scan scanned=LocalPngFolder.scan(dir);if(scanned.pngs.size()!=names.length)throw new AssertionError("Direct file scan: "+scanned.pngs.size());
   ArrayList<FolderMatcher.Source> sources=new ArrayList<>();
   for(File f:scanned.pngs){FolderMatcher.Source s=new FolderMatcher.Source(f.getName(),f.toURI().toString(),null);try(DataInputStream in=new DataInputStream(new FileInputStream(f))){if(in.readLong()!=0x89504e470d0a1a0aL||in.readInt()!=13||in.readInt()!=0x49484452)throw new AssertionError("PNG");s.w=in.readInt();s.h=in.readInt();}sources.add(s);}
   FolderMatcher.Plan plan=FolderMatcher.match(db.entries,sources);
   if(plan.countReady()!=names.length)throw new AssertionError("Match: "+plan.countReady());
   for(FolderMatcher.Match m:plan.ready())if(!FolderMatcher.compatible(m))throw new AssertionError("ratio");
   System.out.println("PASS: "+scanned.pngs.size()+" direct files; "+plan.countReady()+" exact screenshot names matched on actual bank; all PNG headers and ratios valid.");
  }
 }
}

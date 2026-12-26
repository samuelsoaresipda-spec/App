package br.com.texturefusion;

import android.app.*;
import android.os.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import android.text.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
  final int BG=0xff101720,PANEL=0xff1b2634,FG=0xfff1f5fa,MUTED=0xffa8b8ca,ACCENT=0xff45e2bf;
  LinearLayout root,controls; TextView status,selected,details,count; Button add,export; ImageView before,after; EditText search; ListView list;
  SeekBar brightness,contrast,saturation,sharpness,neural; TextView[] values=new TextView[5];
  final ExecutorService worker=Executors.newSingleThreadExecutor(); final Handler main=new Handler(Looper.getMainLooper());
  final ArrayList<TextureDb.Entry> shown=new ArrayList<>(); final LinkedHashMap<Integer,TextureDb.Edit> edits=new LinkedHashMap<>();
  ArrayAdapter<TextureDb.Entry> adapter; TextureDb db; TextureDb.Entry current; File dat,toc,txt; String datName="gta3.etc.dat",tocName="gta3.etc.toc";
  int[] original,replacement; int repW,repH; boolean busy=false; volatile int previewVersion=0; volatile boolean cancel=false; ProgressDialog progress;
  @Override public void onCreate(Bundle state){super.onCreate(state);getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);build();}
  int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
  GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
  TextView label(String s,int sp,int color){TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(sp);return t;}
  LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
  Button button(String text,Runnable fn){Button b=new Button(this);b.setText(text);b.setTextColor(FG);b.setTextSize(12);b.setAllCaps(false);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(PANEL));b.setOnClickListener(v->{if(!busy)fn.run();});return b;}
  void weighted(LinearLayout p,View v,int h){p.addView(v,new LinearLayout.LayoutParams(0,dp(h),1));}
  void build(){
    ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(14),dp(12),dp(14),dp(20));root.setBackgroundColor(BG);scroll.addView(root);setContentView(scroll);
    scroll.setOnApplyWindowInsetsListener((v,in)->{root.setPadding(dp(14)+in.getSystemWindowInsetLeft(),dp(12)+in.getSystemWindowInsetTop(),dp(14)+in.getSystemWindowInsetRight(),dp(20)+in.getSystemWindowInsetBottom());return in.consumeSystemWindowInsets();});scroll.requestApplyInsets();
    TextView title=label("Texture Fusion AI",25,FG);title.setTypeface(null,Typeface.BOLD);root.addView(title);
    root.addView(label("Editor de texturas • processamento local",13,MUTED));
    LinearLayout files=row();weighted(files,button("Abrir DAT",()->pick(1,"*/*")),48);weighted(files,button("Abrir TOC",()->pick(2,"*/*")),48);weighted(files,button("Nomes TXT",()->pick(3,"*/*")),48);root.addView(files);
    status=label("Escolha o DAT e o TOC do mesmo banco.",13,ACCENT);root.addView(status);
    search=new EditText(this);search.setTextColor(FG);search.setHintTextColor(MUTED);search.setSingleLine(true);search.setTextSize(15);search.setHint("Buscar nome ou número da textura");root.addView(search,new LinearLayout.LayoutParams(-1,dp(50)));
    search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){filter();}public void afterTextChanged(Editable e){}});
    list=new ListView(this);list.setDividerHeight(dp(1));list.setBackground(shape(PANEL,9));adapter=new ArrayAdapter<TextureDb.Entry>(this,android.R.layout.simple_list_item_1,shown){@Override public View getView(int pos,View v,android.view.ViewGroup p){TextView t=(TextView)super.getView(pos,v,p);TextureDb.Entry e=getItem(pos);t.setText((edits.containsKey(e.index)?"✓  ":"")+e.toString());t.setTextColor(e.editable()?FG:MUTED);t.setTextSize(13);t.setMinHeight(dp(45));return t;}};
    list.setAdapter(adapter);list.setOnItemClickListener((p,v,i,id)->{if(!busy)open(shown.get(i));});list.setOnTouchListener((v,event)->{v.getParent().requestDisallowInterceptTouchEvent(true);return false;});root.addView(list,new LinearLayout.LayoutParams(-1,dp(190)));
    count=label("Nenhum banco carregado",12,MUTED);root.addView(count);
    selected=label("Selecione uma textura",19,FG);selected.setTypeface(null,Typeface.BOLD);root.addView(selected);
    details=label("Você pode editar qualquer textura suportada.",12,MUTED);root.addView(details);
    LinearLayout captions=row();weighted(captions,label("ORIGINAL",12,MUTED),25);weighted(captions,label("EDITADA",12,ACCENT),25);root.addView(captions);
    LinearLayout compare=row();before=new ImageView(this);after=new ImageView(this);before.setScaleType(ImageView.ScaleType.FIT_CENTER);after.setScaleType(ImageView.ScaleType.FIT_CENTER);before.setBackground(shape(PANEL,8));after.setBackground(shape(PANEL,8));weighted(compare,before,175);weighted(compare,after,175);root.addView(compare);
    controls=new LinearLayout(this);controls.setOrientation(1);root.addView(controls);
    brightness=slider(0,"Luminosidade",100,50);contrast=slider(1,"Contraste",100,50);saturation=slider(2,"Saturação",100,50);sharpness=slider(3,"Nitidez",100,20);neural=slider(4,"IA local experimental",100,45);
    LinearLayout opts=row();weighted(opts,button("Restaurar",()->{replacement=null;brightness.setProgress(50);contrast.setProgress(50);saturation.setProgress(50);sharpness.setProgress(0);neural.setProgress(0);refresh();}),46);weighted(opts,button("Importar PNG",()->{if(current!=null)pick(4,"image/*");else toast("Selecione uma textura");}),46);weighted(opts,button("PNG HD 2×",()->{if(current!=null&&original!=null)createPng();else toast("Selecione uma textura");}),46);root.addView(opts);
    add=button("Salvar ajuste na seleção",()->queueCurrent());add.setTextColor(ACCENT);root.addView(add,new LinearLayout.LayoutParams(-1,dp(50)));
    LinearLayout batch=row();weighted(batch,button("Selecionar busca",()->batch()),48);weighted(batch,button("Remover atual",()->{if(current!=null){edits.remove(current.index);updateCount();}}),48);weighted(batch,button("Limpar seleção",()->{edits.clear();updateCount();}),48);root.addView(batch);
    export=button("EXPORTAR DAT + TOC (0)",()->{if(edits.isEmpty()){toast("Salve ao menos um ajuste");return;}Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);startActivityForResult(i,5);});export.setTextColor(BG);export.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENT));root.addView(export,new LinearLayout.LayoutParams(-1,dp(54)));
    root.addView(button("Buscar materiais CC0 • ambientCG",()->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://ambientcg.com/list")));}catch(Exception e){toast("Navegador indisponível");}}));
    TextView warning=label("Exporta uma cópia. Dimensões e transparência são preservadas no DAT. PNG 2× é independente; a substituição altera cores, não a máscara alfa.",12,MUTED);root.addView(warning);
  }
  SeekBar slider(int idx,String name,int max,int initial){LinearLayout r=row();TextView t=label(name,13,FG);r.addView(t,new LinearLayout.LayoutParams(0,-2,1));values[idx]=label("",12,ACCENT);r.addView(values[idx]);controls.addView(r);SeekBar b=new SeekBar(this);b.setMax(max);b.setProgress(initial);controls.addView(b,new LinearLayout.LayoutParams(-1,dp(34)));b.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar s,int p,boolean u){values[idx].setText(idx<3?String.format(Locale.ROOT,"%+d",p-50):p+"%");if(u)refresh();}public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){refresh();}});values[idx].setText(idx<3?String.format(Locale.ROOT,"%+d",initial-50):initial+"%");return b;}
  Enhance.Settings settings(){return new Enhance.Settings((brightness.getProgress()-50)*1.5f,.5f+contrast.getProgress()/100f,saturation.getProgress()/50f,sharpness.getProgress()/50f,neural.getProgress()/100f);}
  void pick(int req,String mime){Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType(mime);i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,req);}
  void createPng(){Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("image/png");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,current.name.replaceAll("[^a-zA-Z0-9_.-]","_")+"_HD.png");startActivityForResult(i,6);}
  String name(Uri u,String fallback){try(Cursor c=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst()){String s=c.getString(0);if(s!=null&&!s.isEmpty())return s;}}catch(Exception ignored){}return fallback;}
  void copy(InputStream i,OutputStream o)throws IOException{if(i==null||o==null)throw new IOException("Não foi possível abrir o arquivo");byte[] b=new byte[65536];int n;while((n=i.read(b))!=-1){if(cancel)throw new IOException("Operação cancelada");o.write(b,0,n);}}
  File cache(Uri u,String file)throws IOException{File f=new File(getCacheDir(),file);try(InputStream i=getContentResolver().openInputStream(u);OutputStream o=new FileOutputStream(f)){copy(i,o);}catch(IOException e){f.delete();throw e;}return f;}
  void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
  void setBusy(String message){busy=true;cancel=false;progress=new ProgressDialog(this);progress.setMessage(message);progress.setCancelable(false);progress.setButton(DialogInterface.BUTTON_NEGATIVE,"Cancelar",(d,w)->cancel=true);progress.show();}
  void endBusy(){busy=false;if(progress!=null){progress.dismiss();progress=null;}}
  void error(Throwable e){main.post(()->{endBusy();new AlertDialog.Builder(this).setTitle("Não foi possível concluir").setMessage(e.getMessage()==null?e.toString():e.getMessage()).setPositiveButton("OK",null).show();});}
  @Override protected void onActivityResult(int req,int result,Intent intent){super.onActivityResult(req,result,intent);if(result!=RESULT_OK||intent==null||intent.getData()==null||busy)return;Uri u=intent.getData();
    if(req==5){saveBank(u);return;}if(req==6){savePng(u);return;}
    if(req==4){setBusy("Carregando imagem…");worker.execute(()->{try{BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;try(InputStream i=getContentResolver().openInputStream(u)){BitmapFactory.decodeStream(i,null,opt);}if(opt.outWidth<1||opt.outHeight<1||opt.outWidth>4096||opt.outHeight>4096)throw new IOException("Imagem inválida ou maior que 4096 × 4096");Bitmap b;try(InputStream i=getContentResolver().openInputStream(u)){b=BitmapFactory.decodeStream(i);}if(b==null)throw new IOException("Imagem inválida");int w=b.getWidth(),h=b.getHeight();int[] px=new int[w*h];b.getPixels(px,0,w,0,0,w,h);b.recycle();main.post(()->{replacement=px;repW=w;repH=h;endBusy();refresh();});}catch(Throwable e){error(e);}});return;}
    if(req<1||req>3)return;String filename=name(u,req==1?"gta3.etc.dat":req==2?"gta3.etc.toc":"gta3.txt");
    setBusy("Importando "+filename+"…");worker.execute(()->{try{
      File f=cache(u,req==1?"input.dat.tmp":req==2?"input.toc.tmp":"input.txt.tmp");
      if(req==3){if(db!=null)db.loadNames(f);txt=f;main.post(()->{endBusy();filter();status.setText("Nomes carregados. Edite qualquer textura.");});return;}
      if(db!=null){db.close();db=null;}
      File target=new File(getCacheDir(),req==1?"input.dat":"input.toc");if(target.exists()&&!target.delete())throw new IOException("Cache ocupado");if(!f.renameTo(target))throw new IOException("Falha ao importar");
      if(req==1){dat=target;datName=filename;}else{toc=target;tocName=filename;}
      TextureDb opened=null;String info;
      if(dat!=null&&toc!=null){opened=new TextureDb(dat,toc,null);if(txt!=null){try{opened.loadNames(txt);}catch(IOException ignored){txt=null;}}int valid=opened.validateAll((done,total)->{if(cancel)throw new IOException("Operação cancelada");});info=valid+" texturas editáveis de "+opened.entries.size()+" · selecione para editar";}
      else info="Importado "+filename+". Falta "+(dat==null?"DAT":"TOC")+".";
      TextureDb next=opened;main.post(()->{db=next;edits.clear();current=null;original=null;replacement=null;before.setImageDrawable(null);after.setImageDrawable(null);selected.setText("Selecione uma textura");endBusy();status.setText(info);filter();updateCount();});
    }catch(Throwable e){main.post(()->{db=null;current=null;original=null;edits.clear();filter();updateCount();});error(e);}});
  }
  void filter(){shown.clear();if(db!=null){String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);for(TextureDb.Entry e:db.entries)if(q.isEmpty()||e.name.toLowerCase(Locale.ROOT).contains(q)||String.valueOf(e.index).contains(q))shown.add(e);}adapter.notifyDataSetChanged();count.setText(shown.size()+" resultados · "+edits.size()+" selecionadas");}
  void updateCount(){adapter.notifyDataSetChanged();count.setText(shown.size()+" resultados · "+edits.size()+" selecionadas");export.setText("EXPORTAR DAT + TOC ("+edits.size()+")");}
  void open(TextureDb.Entry e){if(!e.editable()){toast("Formato preservado; edição não disponível");return;}setBusy("Decodificando textura…");worker.execute(()->{try{int[] px=db.preview(e);main.post(()->{current=e;original=px;replacement=null;selected.setText(e.name);details.setText(e.width+" × "+e.height+"  •  "+(e.block==8?"BC1":"BC3")+"  •  índice "+e.index);before.setImageBitmap(Bitmap.createBitmap(px,e.width,e.height,Bitmap.Config.ARGB_8888));endBusy();refresh();});}catch(Throwable ex){error(ex);}});}
  TextureDb.Edit getEdit(Enhance.Settings s,int[] rep,int rw,int rh){return (e,px,w,h)->{int[] source=rep==null?px:Enhance.resize(rep,rw,rh,w,h);return Enhance.process(source,w,h,s);};}
  void refresh(){if(current==null||original==null)return;int v=++previewVersion;TextureDb.Entry e=current;int[] px=original;TextureDb.Edit edit=getEdit(settings(),replacement,repW,repH);worker.execute(()->{if(v!=previewVersion)return;try{int[] result=edit.apply(e,px,e.width,e.height);for(int i=0;i<result.length;i++)result[i]=(result[i]&0xffffff)|(px[i]&0xff000000);Bitmap b=Bitmap.createBitmap(result,e.width,e.height,Bitmap.Config.ARGB_8888);main.post(()->{if(v==previewVersion)after.setImageBitmap(b);else b.recycle();});}catch(Throwable ex){error(ex);}});}
  void queueCurrent(){if(current==null||original==null){toast("Selecione uma textura");return;}edits.put(current.index,getEdit(settings(),replacement,repW,repH));updateCount();toast("Ajuste salvo na seleção");}
  void batch(){if(db==null||shown.isEmpty()){toast("Nenhum resultado");return;}if(replacement!=null){toast("Para várias texturas, remova a imagem importada");return;}ArrayList<TextureDb.Entry> group=new ArrayList<>();for(TextureDb.Entry e:shown)if(e.editable())group.add(e);if(group.isEmpty())return;Enhance.Settings s=settings();new AlertDialog.Builder(this).setTitle("Aplicar ajustes a "+group.size()+" texturas?").setMessage("Inclui todas as texturas compatíveis da busca atual, inclusive carros e skins caso estejam na lista. As outras ficam intactas.").setNegativeButton("Cancelar",null).setPositiveButton("Selecionar",(d,w)->{for(TextureDb.Entry e:group)edits.put(e.index,getEdit(s,null,0,0));updateCount();}).show();}
  Uri targetFile(Uri parent,String mime,String filename)throws IOException{Uri u=DocumentsContract.createDocument(getContentResolver(),parent,mime,filename);if(u==null)throw new IOException("Não foi possível criar "+filename);return u;}
  void saveBank(Uri tree){if(db==null||edits.isEmpty())return;Map<Integer,TextureDb.Edit> snapshot=new LinkedHashMap<>(edits);setBusy("Gerando DAT e TOC…");worker.execute(()->{
    File d=new File(getCacheDir(),"edited.dat"),t=new File(getCacheDir(),"edited.toc");Uri dir=null,du=null,tu=null;
    try{int n=db.export(d,t,snapshot,(done,total)->{if(cancel)throw new IOException("Operação cancelada");if(done%128==0||done==total)main.post(()->{if(progress!=null)progress.setMessage("Validando texturas: "+done+" / "+total);});});
      Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));dir=targetFile(parent,DocumentsContract.Document.MIME_TYPE_DIR,"TextureFusion_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",Locale.ROOT).format(new Date()));du=targetFile(dir,"application/octet-stream",datName);tu=targetFile(dir,"application/octet-stream",tocName);
      try(InputStream i=new FileInputStream(d);OutputStream o=getContentResolver().openOutputStream(du)){copy(i,o);}try(InputStream i=new FileInputStream(t);OutputStream o=getContentResolver().openOutputStream(tu)){copy(i,o);}
      main.post(()->{endBusy();new AlertDialog.Builder(this).setTitle("Exportação concluída").setMessage(n+" texturas editadas. DAT e TOC validados e salvos em uma nova pasta TextureFusion. Os originais não foram modificados.").setPositiveButton("OK",null).show();});
    }catch(Throwable e){if(du!=null)try{DocumentsContract.deleteDocument(getContentResolver(),du);}catch(Exception ignored){}if(tu!=null)try{DocumentsContract.deleteDocument(getContentResolver(),tu);}catch(Exception ignored){}if(dir!=null)try{DocumentsContract.deleteDocument(getContentResolver(),dir);}catch(Exception ignored){}error(e);}finally{d.delete();t.delete();}
  });}
  void savePng(Uri u){if(current==null||original==null)return;TextureDb.Entry e=current;int[] px=original,rep=replacement;int rw=repW,rh=repH;Enhance.Settings s=settings();setBusy("Gerando PNG HD…");worker.execute(()->{try{int w=Math.min(4096,e.width*2),h=Math.min(4096,e.height*2);int[] src=rep==null?Enhance.resize(px,e.width,e.height,w,h):Enhance.resize(rep,rw,rh,w,h);int[] dst=Enhance.process(src,w,h,s);int[] alpha=Enhance.resize(px,e.width,e.height,w,h);for(int i=0;i<dst.length;i++)dst[i]=(dst[i]&0xffffff)|(alpha[i]&0xff000000);Bitmap b=Bitmap.createBitmap(dst,w,h,Bitmap.Config.ARGB_8888);try(OutputStream o=getContentResolver().openOutputStream(u)){if(o==null||!b.compress(Bitmap.CompressFormat.PNG,100,o))throw new IOException("Erro no PNG");}b.recycle();main.post(()->{endBusy();toast("PNG HD salvo: "+w+" × "+h);});}catch(Throwable ex){error(ex);}});}
  @Override protected void onDestroy(){super.onDestroy();cancel=true;worker.shutdown();}
}

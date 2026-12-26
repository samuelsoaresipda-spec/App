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
import android.provider.Settings;
import android.content.pm.PackageManager;
import android.view.*;
import android.widget.*;
import android.text.*;
import android.util.LruCache;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
  final int BG=0xff101720,PANEL=0xff1b2634,FG=0xfff1f5fa,MUTED=0xffa8b8ca,ACCENT=0xff45e2bf;
  LinearLayout root,controls; TextView status,selected,details,count; Button add,export; ImageView before,after; EditText search; GridView list; TextView aiStatus; RadioGroup resolution; int factor=1; boolean resChanging=false;
  SeekBar brightness,contrast,saturation,sharpness,neural; TextView[] values=new TextView[5];
  final ExecutorService worker=Executors.newSingleThreadExecutor(); final Handler main=new Handler(Looper.getMainLooper());
  final ArrayList<TextureDb.Entry> shown=new ArrayList<>(); final LinkedHashMap<Integer,TextureDb.Edit> edits=new LinkedHashMap<>();
  BaseAdapter adapter; volatile TextureDb db; TextureDb.Entry current; File dat,toc,txt; String datName="gta3.etc.dat",tocName="gta3.etc.toc",txtName="gta3.txt";
  final RealSr realSr=new RealSr(); final ThreadPoolExecutor thumbnails=new ThreadPoolExecutor(2,2,20,TimeUnit.SECONDS,new LinkedBlockingQueue<Runnable>(48),new ThreadPoolExecutor.DiscardOldestPolicy());
  final LruCache<String,Bitmap> thumbCache=new LruCache<String,Bitmap>(12*1024*1024){protected int sizeOf(String k,Bitmap b){return b.getByteCount();}};
  FolderMatcher.Plan pendingBatch,lastBatch; boolean keepBatchHD=true,useBatchAlpha=false,lastBatchAlpha=false; Set<Integer> lastApplied=Collections.emptySet(); Map<Integer,String> lastFailures=Collections.emptyMap();
  boolean localPickerSingle=false;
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
    list=new GridView(this);list.setNumColumns(3);list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);list.setVerticalSpacing(dp(7));list.setHorizontalSpacing(dp(7));
    adapter=new BaseAdapter(){
      public int getCount(){return shown.size();}public Object getItem(int p){return shown.get(p);}public long getItemId(int p){return shown.get(p).index;}
      public View getView(int pos,View convert,ViewGroup parent){
        LinearLayout tile;ImageView image;TextView name,meta;
        if(convert==null){tile=new LinearLayout(MainActivity.this);tile.setOrientation(1);tile.setPadding(dp(6),dp(6),dp(6),dp(6));tile.setLayoutParams(new AbsListView.LayoutParams(-1,dp(134)));
          image=new ImageView(MainActivity.this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setBackground(shape(BG,6));tile.addView(image,new LinearLayout.LayoutParams(-1,dp(83)));
          name=label("",11,FG);name.setSingleLine(true);name.setEllipsize(android.text.TextUtils.TruncateAt.END);tile.addView(name);
          meta=label("",10,MUTED);meta.setSingleLine(true);tile.addView(meta);convert=tile;
        }else{tile=(LinearLayout)convert;image=(ImageView)tile.getChildAt(0);name=(TextView)tile.getChildAt(1);meta=(TextView)tile.getChildAt(2);}
        TextureDb.Entry e=shown.get(pos);boolean checked=edits.containsKey(e.index);tile.setBackground(shape(checked?0xff214c49:PANEL,8));
        name.setText((checked?"✓ ":"")+e.name);meta.setText(e.width+" × "+e.height+" "+(e.editable()?"":"• leitura"));image.setImageDrawable(null);
        TextureDb bank=db;String key=System.identityHashCode(bank)+":"+e.index;image.setTag(key);Bitmap cached=thumbCache.get(key);
        if(cached!=null)image.setImageBitmap(cached);else if(bank!=null&&e.editable())thumbnails.execute(()->{
          if(db!=bank||!key.equals(image.getTag()))return;
          try{TextureDb.Thumb t=bank.thumbnail(e);Bitmap pic=Bitmap.createBitmap(t.pixels,t.w,t.h,Bitmap.Config.ARGB_8888);thumbCache.put(key,pic);
            main.post(()->{if(db==bank&&key.equals(image.getTag()))image.setImageBitmap(pic);});
          }catch(Throwable ignored){}
        });
        return convert;
      }
    };
    list.setAdapter(adapter);list.setOnItemClickListener((p,v,i,id)->{if(!busy)open(shown.get(i));});list.setOnTouchListener((v,event)->{int a=event.getActionMasked();v.getParent().requestDisallowInterceptTouchEvent(a!=MotionEvent.ACTION_UP&&a!=MotionEvent.ACTION_CANCEL);return false;});root.addView(list,new LinearLayout.LayoutParams(-1,dp(284)));
    count=label("Nenhum banco carregado",12,MUTED);root.addView(count);
    Button exportAll=button("EXPORTAR TODOS OS PNGs",()->pickPngFolder());exportAll.setTextColor(ACCENT);root.addView(exportAll,new LinearLayout.LayoutParams(-1,dp(50)));
    Button replaceAll=button("SUBSTITUIR EM LOTE • PASTA PNG",()->pickReplacementFolder());replaceAll.setTextColor(BG);replaceAll.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENT));root.addView(replaceAll,new LinearLayout.LayoutParams(-1,dp(50)));
    root.addView(button("Ver último relatório de substituição",()->{if(lastBatch==null)toast("Nenhuma substituição concluída");else showReplacementReport(lastBatch,true,lastApplied,lastFailures);}),new LinearLayout.LayoutParams(-1,dp(44)));


    selected=label("Selecione uma textura",19,FG);selected.setTypeface(null,Typeface.BOLD);root.addView(selected);
    details=label("Você pode editar qualquer textura suportada.",12,MUTED);root.addView(details);
    LinearLayout captions=row();weighted(captions,label("ORIGINAL",12,MUTED),25);weighted(captions,label("EDITADA",12,ACCENT),25);root.addView(captions);
    LinearLayout compare=row();before=new ImageView(this);after=new ImageView(this);before.setScaleType(ImageView.ScaleType.FIT_CENTER);after.setScaleType(ImageView.ScaleType.FIT_CENTER);before.setBackground(shape(PANEL,8));after.setBackground(shape(PANEL,8));weighted(compare,before,175);weighted(compare,after,175);root.addView(compare);
    TextView resLabel=label("Resolução de saída",14,FG);resLabel.setTypeface(null,Typeface.BOLD);root.addView(resLabel);
    resolution=new RadioGroup(this);resolution.setOrientation(RadioGroup.HORIZONTAL);
    for(int i=0;i<3;i++){RadioButton b=new RadioButton(this);b.setId(100+i);b.setText(i==0?"Original":i==1?"2× HD":"4× Ultra");b.setTextColor(FG);b.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));resolution.addView(b,new RadioGroup.LayoutParams(0,dp(44),1));}
    resolution.check(100);resolution.setOnCheckedChangeListener((g,id)->{if(resChanging)return;int next=id==101?2:id==102?4:1;if(current!=null&&((long)current.width*next>4096||(long)current.height*next>4096)){toast("Limite de 4096 pixels por lado");setFactor(1);return;}factor=next;refresh();updateDetails();});root.addView(resolution);
    Button ai=button("✦  RECONSTRUIR COM IA",()->runAi());ai.setTextColor(BG);ai.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENT));root.addView(ai,new LinearLayout.LayoutParams(-1,dp(52)));
    aiStatus=label("Real-ESRGAN • modelo local, sem internet ou API.",12,MUTED);root.addView(aiStatus);
    controls=new LinearLayout(this);controls.setOrientation(1);root.addView(controls);
    brightness=slider(0,"Luminosidade",100,50);contrast=slider(1,"Contraste",100,50);saturation=slider(2,"Saturação",100,50);sharpness=slider(3,"Nitidez",100,20);neural=slider(4,"Detalhe fino (IA leve)",100,0);
    LinearLayout opts=row();weighted(opts,button("Restaurar",()->{replacement=null;setFactor(1);aiStatus.setText("Real-ESRGAN • modelo local, sem internet ou API.");brightness.setProgress(50);contrast.setProgress(50);saturation.setProgress(50);sharpness.setProgress(0);neural.setProgress(0);refresh();}),46);weighted(opts,button("Importar PNG",()->{if(current!=null)choosePngAccess(true);else toast("Selecione uma textura");}),46);weighted(opts,button("Exportar PNG",()->{if(current!=null&&original!=null)createPng();else toast("Selecione uma textura");}),46);root.addView(opts);
    add=button("Salvar ajuste na seleção",()->queueCurrent());add.setTextColor(ACCENT);root.addView(add,new LinearLayout.LayoutParams(-1,dp(50)));
    LinearLayout batch=row();weighted(batch,button("Selecionar busca",()->batch()),48);weighted(batch,button("Remover atual",()->{if(current!=null){edits.remove(current.index);updateCount();}}),48);weighted(batch,button("Limpar seleção",()->{edits.clear();updateCount();}),48);root.addView(batch);
    export=button("EXPORTAR DAT + TOC (0)",()->exportPick());export.setTextColor(BG);export.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENT));root.addView(export,new LinearLayout.LayoutParams(-1,dp(54)));
    root.addView(button("Buscar materiais CC0 • ambientCG",()->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://ambientcg.com/list")));}catch(Exception e){toast("Navegador indisponível");}}));
    TextView warning=label("Exporta uma cópia. Resolução 2×/4× altera o DAT e TOC; importe o TXT para atualizar também seus metadados. A compatibilidade de HD no jogo é experimental.",12,MUTED);root.addView(warning);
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
  @Override protected void onActivityResult(int req,int result,Intent intent){super.onActivityResult(req,result,intent);
    if(req==10){if(hasDirectAccess())openLocalPicker(localStart(),localPickerSingle);else toast("Acesso direto não autorizado. Use o seletor Android ou conceda a permissão.");return;}
    if(result!=RESULT_OK||intent==null||intent.getData()==null||busy)return;Uri u=intent.getData();
    if(req==5){saveBank(u);return;}if(req==6){savePng(u);return;}if(req==7){saveAllPng(u);return;}if(req==8){scanReplacementFolder(u);return;}if(req==9){saveReplacementBank(u);return;}
    if(req==4){importSinglePng(u);return;}
    if(req<1||req>3)return;String filename=name(u,req==1?"gta3.etc.dat":req==2?"gta3.etc.toc":"gta3.txt");
    setBusy("Importando "+filename+"…");worker.execute(()->{try{
      File f=cache(u,req==1?"input.dat.tmp":req==2?"input.toc.tmp":"input_"+System.nanoTime()+".txt.tmp");
      if(req==3){if(db!=null)db.loadNames(f);File oldTxt=txt;txt=f;txtName=filename;if(oldTxt!=null&&!oldTxt.equals(f))oldTxt.delete();main.post(()->{endBusy();filter();status.setText("Nomes carregados. Edite qualquer textura.");});return;}
      if(db!=null){TextureDb old=db;db=null;thumbnails.getQueue().clear();thumbCache.evictAll();old.close();}
      File target=new File(getCacheDir(),req==1?"input.dat":"input.toc");if(target.exists()&&!target.delete())throw new IOException("Cache ocupado");if(!f.renameTo(target))throw new IOException("Falha ao importar");
      if(req==1){dat=target;datName=filename;}else{toc=target;tocName=filename;}
      TextureDb opened=null;String info;
      if(dat!=null&&toc!=null){opened=new TextureDb(dat,toc,null);if(txt!=null){try{opened.loadNames(txt);}catch(IOException ignored){txt=null;}}int valid=opened.validateAll((done,total)->{if(cancel)throw new IOException("Operação cancelada");});info=valid+" texturas editáveis de "+opened.entries.size()+" · selecione para editar";}
      else info="Importado "+filename+". Falta "+(dat==null?"DAT":"TOC")+".";
      TextureDb next=opened;main.post(()->{db=next;edits.clear();pendingBatch=null;lastBatch=null;current=null;original=null;replacement=null;setFactor(1);before.setImageDrawable(null);after.setImageDrawable(null);selected.setText("Selecione uma textura");endBusy();status.setText(info);filter();updateCount();});
    }catch(Throwable e){main.post(()->{db=null;current=null;original=null;edits.clear();filter();updateCount();});error(e);}});
  }
  void importSinglePng(Uri u){setBusy("Carregando imagem…");worker.execute(()->{try{BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;try(InputStream i=getContentResolver().openInputStream(u)){BitmapFactory.decodeStream(i,null,opt);}if(opt.outWidth<1||opt.outHeight<1||opt.outWidth>4096||opt.outHeight>4096)throw new IOException("Imagem inválida ou maior que 4096 × 4096");Bitmap b;try(InputStream i=getContentResolver().openInputStream(u)){b=BitmapFactory.decodeStream(i);}if(b==null)throw new IOException("Imagem inválida");int w=b.getWidth(),h=b.getHeight();int[] px=new int[w*h];b.getPixels(px,0,w,0,0,w,h);b.recycle();main.post(()->{replacement=px;repW=w;repH=h;endBusy();refresh();});}catch(Throwable e){error(e);}});}
  void filter(){shown.clear();if(db!=null){String q=search.getText().toString().trim().toLowerCase(Locale.ROOT);for(TextureDb.Entry e:db.entries)if(q.isEmpty()||e.name.toLowerCase(Locale.ROOT).contains(q)||String.valueOf(e.index).contains(q))shown.add(e);}adapter.notifyDataSetChanged();count.setText(shown.size()+" resultados · "+edits.size()+" selecionadas");}
  void updateCount(){adapter.notifyDataSetChanged();count.setText(shown.size()+" resultados · "+edits.size()+" selecionadas");export.setText("EXPORTAR DAT + TOC ("+edits.size()+")");}
  void open(TextureDb.Entry e){if(!e.editable()){toast("Formato preservado; edição não disponível");return;}setBusy("Decodificando textura…");worker.execute(()->{try{int[] px=db.preview(e);main.post(()->{current=e;original=px;replacement=null;setFactor(1);aiStatus.setText("Real-ESRGAN • modelo local, sem internet ou API.");selected.setText(e.name);updateDetails();before.setImageBitmap(Bitmap.createBitmap(px,e.width,e.height,Bitmap.Config.ARGB_8888));endBusy();refresh();});}catch(Throwable ex){error(ex);}});}
  void setFactor(int n){factor=n;resChanging=true;if(resolution!=null)resolution.check(n==1?100:n==2?101:102);resChanging=false;updateDetails();}
  void updateDetails(){if(current!=null)details.setText(current.width+" × "+current.height+"  →  "+(current.width*factor)+" × "+(current.height*factor)+"  •  "+(current.block==8?"BC1":"BC3"));}
  TextureDb.Edit getEdit(Enhance.Settings s,int[] rep,int rw,int rh,int scale){return new TextureDb.Edit(){
    public int scale(){return scale;}
    public int[] apply(TextureDb.Entry e,int[] px,int w,int h){int[] source=rep==null?px:(rw==w&&rh==h?rep:Enhance.resize(rep,rw,rh,w,h));return Enhance.process(source,w,h,s);}
  };}
  void refresh(){if(current==null||original==null||busy)return;int v=++previewVersion;TextureDb.Entry e=current;int[] px=original,rep=replacement;int rw=repW,rh=repH;Enhance.Settings s=settings();int scale=factor;
    worker.execute(()->{if(v!=previewVersion)return;try{
      int w=e.width*scale,h=e.height*scale;float shrink=Math.min(1f,768f/Math.max(w,h));w=Math.max(1,Math.round(w*shrink));h=Math.max(1,Math.round(h*shrink));int[] alpha=Enhance.resize(px,e.width,e.height,w,h);int[] source=rep==null?alpha:Enhance.resize(rep,rw,rh,w,h);
      int[] result=Enhance.process(source,w,h,s);for(int i=0;i<result.length;i++)result[i]=(result[i]&0xffffff)|(alpha[i]&0xff000000);Bitmap b=Bitmap.createBitmap(result,w,h,Bitmap.Config.ARGB_8888);main.post(()->{if(v==previewVersion)after.setImageBitmap(b);else b.recycle();});
    }catch(Throwable ex){error(ex);}});}
  void runAi(){if(current==null||original==null){toast("Selecione uma textura na galeria");return;}if(factor==1){if(current.width*2>4096||current.height*2>4096){toast("Textura muito grande para 2×");return;}setFactor(2);}
    TextureDb.Entry e=current;int[] src=original;int scale=factor;setBusy("Real-ESRGAN: preparando rede neural…");aiStatus.setText("Reconstrução em andamento…");
    worker.execute(()->{try{int[] hd=realSr.run(this,src,e.width,e.height,scale,()->cancel,(done,total)->main.post(()->{if(progress!=null)progress.setMessage("IA local: bloco "+done+" / "+total);}));
      if(cancel)throw new IOException("IA cancelada");
      main.post(()->{replacement=hd;repW=e.width*scale;repH=e.height*scale;sharpness.setProgress(0);neural.setProgress(0);endBusy();aiStatus.setText("IA concluída • "+repW+" × "+repH+" • salve o ajuste para exportar");refresh();});
    }catch(Throwable ex){main.post(()->aiStatus.setText("IA não concluída; imagem original preservada."));error(ex);}});
  }
  void queueCurrent(){if(current==null||original==null){toast("Selecione uma textura");return;}if(current.width*factor>4096||current.height*factor>4096){toast("Resolução excede 4096");return;}edits.put(current.index,getEdit(settings(),replacement,repW,repH,factor));updateCount();toast("Ajuste salvo na seleção • "+(factor==1?"Original":factor+"×"));}
  void batch(){if(db==null||shown.isEmpty()){toast("Nenhum resultado");return;}if(replacement!=null){toast("Para várias texturas, restaure a imagem importada ou reconstruída");return;}ArrayList<TextureDb.Entry> group=new ArrayList<>();int scale=factor;for(TextureDb.Entry e:shown)if(e.editable()&&e.width*scale<=4096&&e.height*scale<=4096)group.add(e);if(group.isEmpty())return;Enhance.Settings s=settings();new AlertDialog.Builder(this).setTitle("Aplicar ajustes a "+group.size()+" texturas?").setMessage("Resolução: "+scale+"×. Este lote utiliza os filtros e redimensionamento, não o modelo Real-ESRGAN individual. Atenção: HD pode aumentar muito o banco.").setNegativeButton("Cancelar",null).setPositiveButton("Selecionar",(d,w)->{for(TextureDb.Entry e:group)edits.put(e.index,getEdit(s,null,0,0,scale));updateCount();}).show();}
  Uri targetFile(Uri parent,String mime,String filename)throws IOException{
    Uri created=DocumentsContract.createDocument(getContentResolver(),parent,mime,filename);
    if(created==null)throw new IOException("Não foi possível criar "+filename);
    // Some document providers return a standalone document URI; retain the selected tree grant
    // for all nested folders and files so opening and writing still has permission.
    if(DocumentsContract.isTreeUri(parent))return DocumentsContract.buildDocumentUriUsingTree(parent,DocumentsContract.getDocumentId(created));
    return created;
  }
  int countVisiblePngs(Uri tree,Uri dir)throws IOException{
    Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(dir));int n=0;
    try(Cursor c=getContentResolver().query(children,new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){
      if(c==null)throw new IOException("Pasta não pôde ser consultada");
      while(c.moveToNext()){String name=c.getString(0);if(name!=null&&name.toLowerCase(Locale.ROOT).endsWith(".png"))n++;}
    }return n;
  }
  void exportPick(){if(edits.isEmpty()){toast("Salve ao menos um ajuste");return;}boolean hd=false;for(TextureDb.Edit edit:edits.values())if(edit.scale()>1)hd=true;Runnable choose=()->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);startActivityForResult(i,5);};if(!hd){choose.run();return;}new AlertDialog.Builder(this).setTitle("Exportar texturas HD?").setMessage(txt==null?"Você não carregou o TXT. DAT e TOC terão as novas dimensões, mas o jogo pode exigir atualização do TXT. Recomendamos importar o TXT antes do teste.":"As dimensões serão alteradas no DAT e também no TXT. Teste com backup: o jogo pode ter limites de resolução.").setNegativeButton("Cancelar",null).setPositiveButton("Exportar",(d,w)->choose.run()).show();}
  void pickPngFolder(){
    TextureDb bank=db;if(bank==null){toast("Abra DAT e TOC primeiro");return;}
    int n=0;for(TextureDb.Entry e:bank.entries)if(e.editable())n++;
    if(n==0){toast("Não há texturas compatíveis");return;}
    new AlertDialog.Builder(this).setTitle("Exportar banco inteiro em PNG?")
      .setMessage(n+" imagens na resolução original, sem IA, filtros ou alterações. "+(txt==null?"Importe o TXT antes para manter os nomes reais; sem ele, serão usados os índices. ":"")+"Escolha uma pasta. O processo pode levar alguns minutos.")
      .setNegativeButton("Cancelar",null).setPositiveButton("Escolher pasta",(d,w)->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivityForResult(i,7);}).show();
  }
  void saveAllPng(Uri tree){
    final TextureDb bank=db;if(bank==null)return;
    final ArrayList<TextureDb.Entry> entries=new ArrayList<>(bank.entries);final int total=entries.size();final String prefix="PNGs_"+datName.replaceFirst("(?i)\\.dat$","").replaceAll("[^a-zA-Z0-9_.-]","_");
    final String folder=prefix+"_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",Locale.ROOT).format(new Date());
    setBusy("Preparando extração de PNGs…");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    thumbnails.getQueue().clear();
    worker.execute(()->{
      int ok=0,skip=0,fail=0,done=0;String failure="";Uri dir=null;Set<String> used=new HashSet<>();StringBuilder report=new StringBuilder("indice,nome,arquivo,largura,altura,status\r\n");
      try{
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));dir=targetFile(parent,DocumentsContract.Document.MIME_TYPE_DIR,folder);
        for(TextureDb.Entry e:entries){
          if(cancel)break;
          String filename="",state;
          if(!e.editable()){skip++;state="FORMATO_NAO_SUPORTADO";}
          else{
            filename=PngWriter.filename(e.name,e.index,used);Uri file=null;
            try{
              int[] pixels=bank.preview(e);
              if(cancel)break;
              file=targetFile(dir,"image/png",filename);
              try(OutputStream out=getContentResolver().openOutputStream(file)){PngWriter.write(out,pixels,e.width,e.height);}
              ok++;state="OK";
            }catch(IOException|RuntimeException ex){
              if(file!=null)try{DocumentsContract.deleteDocument(getContentResolver(),file);}catch(Exception ignored){}
              fail++;state="ERRO: "+String.valueOf(ex.getMessage());if(failure.isEmpty())failure=state;
            }
          }
          report.append(e.index).append(',').append(PngWriter.csv(e.name)).append(',').append(PngWriter.csv(filename)).append(',').append(e.width).append(',').append(e.height).append(',').append(PngWriter.csv(state)).append("\r\n");
          done++;if(done%16==0||done==total){final int d=done,n=ok;main.post(()->{if(progress!=null)progress.setMessage("Exportando PNG: "+d+" / "+total+"\n"+n+" imagens salvas");});}
          if(fail>=8&&ok==0)break;
        }
        try{Uri index=targetFile(dir,"text/csv","_indice.csv");try(OutputStream out=getContentResolver().openOutputStream(index)){if(out==null)throw new IOException("Índice indisponível");out.write(report.toString().getBytes("UTF-8"));}}
        catch(Exception ex){if(failure.isEmpty())failure="Não foi possível gravar o índice CSV.";}
        int visible=-1;try{visible=countVisiblePngs(tree,dir);}catch(Exception ignored){}
        final int exported=ok,skipped=skip,failed=fail,processed=done,verifiedVisible=visible;final String warning=failure;final boolean cancelled=cancel;
        main.post(()->{getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);endBusy();new AlertDialog.Builder(this)
          .setTitle(cancelled?"Exportação interrompida":processed<total?"Exportação parcial":"Extração concluída")
          .setMessage(exported+" PNGs salvos em "+folder+".\n"+(verifiedVisible>=0?verifiedVisible+" PNGs encontrados na pasta pelo Android.\n":"")+skipped+" não compatíveis; "+failed+" falhas; "+(total-processed)+" não processadas.\n"+(warning.isEmpty()?"":"\n"+warning+"\n")+"As imagens já salvas foram mantidas. Os originais não foram alterados.").setPositiveButton("OK",null).show();});
      }catch(Throwable ex){main.post(()->getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));error(ex);}
    });
  }
  void pickReplacementFolder(){
    if(db==null){toast("Abra o DAT e TOC do GTA que deseja modificar");return;}
    if(txt==null){new AlertDialog.Builder(this).setTitle("TXT necessário").setMessage("Carregue também o TXT do banco de destino. A substituição em lote precisa dos nomes reais para não trocar texturas erradas.").setPositiveButton("Abrir TXT",(d,w)->pick(3,"*/*")).setNegativeButton("Cancelar",null).show();return;}
    choosePngAccess(false);
  }
  boolean hasDirectAccess(){
    return Build.VERSION.SDK_INT>=30?Environment.isExternalStorageManager():checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
  }
  void choosePngAccess(boolean single){
    new AlertDialog.Builder(this).setTitle(single?"Importar PNG":"Escolher pasta de PNGs")
      .setMessage("A leitura direta encontra os PNGs reais da memória, mesmo quando o seletor do Android não os exibe. Recomendado para pastas grandes. Nenhum arquivo será modificado durante a leitura.")
      .setPositiveButton("Leitura direta",(d,w)->requestDirectAccess(single))
      .setNeutralButton("Seletor Android",(d,w)->{if(single)pick(4,"*/*");else {Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);startActivityForResult(i,8);}})
      .setNegativeButton("Cancelar",null).show();
  }
  void requestDirectAccess(boolean single){
    localPickerSingle=single;
    if(hasDirectAccess()){openLocalPicker(localStart(),single);return;}
    new AlertDialog.Builder(this).setTitle("Permitir acesso aos arquivos?")
      .setMessage("Para ler diretamente pastas como Download/Skins, o Android exige a permissão de acesso a todos os arquivos (ou leitura do armazenamento em versões antigas). Ative para Texture Fusion AI e volte. O app só lerá a pasta que você escolher.")
      .setNegativeButton("Cancelar",null).setPositiveButton("Abrir permissões",(d,w)->{
        if(Build.VERSION.SDK_INT>=30){try{startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName())),10);}catch(Exception e){try{startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),10);}catch(Exception ex){toast("Abra permissões do aplicativo nas configurações.");}}}
        else requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},11);
      }).show();
  }
  @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] result){
    super.onRequestPermissionsResult(requestCode,permissions,result);
    if(requestCode==11&&hasDirectAccess())openLocalPicker(localStart(),localPickerSingle);
  }
  File localStart(){
    File download=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    File last=new File(getPreferences(MODE_PRIVATE).getString("last_png_folder",download.getAbsolutePath()));
    return last.isDirectory()?last:Environment.getExternalStorageDirectory();
  }
  void openLocalPicker(File folder,boolean single){
    // The custom browser stays inside shared internal storage and opens only the chosen directory.
    try{folder=folder.getCanonicalFile();File base=Environment.getExternalStorageDirectory().getCanonicalFile();
      if(!folder.equals(base)&&!folder.getPath().startsWith(base.getPath()+File.separator))folder=base;
      final File dir=folder,rootDir=base;
      File[] children=dir.listFiles();
      if(children==null){new AlertDialog.Builder(this).setTitle("Pasta inacessível").setMessage(dir.getPath()).setPositiveButton("Voltar",(d,w)->openLocalPicker(rootDir,single)).show();return;}
      ArrayList<File> options=new ArrayList<>();int pngCount=0;
      for(File f:children){if(f.isDirectory()&&!f.getName().startsWith("."))options.add(f);else if(f.isFile()&&LocalPngFolder.isPng(f.getName())){pngCount++;if(single)options.add(f);}}
      Collections.sort(options,(a,b)->a.isDirectory()!=b.isDirectory()?(a.isDirectory()?-1:1):a.getName().compareToIgnoreCase(b.getName()));
      LinearLayout body=new LinearLayout(this);body.setOrientation(1);body.setPadding(dp(14),dp(8),dp(14),dp(4));
      body.addView(label(dir.getPath(),12,MUTED));body.addView(label(pngCount+" PNGs nesta pasta",14,ACCENT));
      EditText query=new EditText(this);query.setSingleLine(true);query.setHint(single?"Buscar pasta ou PNG":"Buscar subpasta");body.addView(query);
      ListView list=new ListView(this);body.addView(list,new LinearLayout.LayoutParams(-1,dp(280)));
      ArrayList<File> visible=new ArrayList<>();ArrayAdapter<String> names=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1);list.setAdapter(names);
      Runnable update=()->{visible.clear();names.clear();String q=query.getText().toString().trim().toLowerCase(Locale.ROOT);
        ArrayList<String> labels=new ArrayList<>();if(!dir.equals(rootDir)){visible.add(dir.getParentFile());labels.add("↑  Voltar uma pasta");}
        for(File f:options)if(f.getName().toLowerCase(Locale.ROOT).contains(q)){visible.add(f);labels.add((f.isDirectory()?"📁  ":"")+f.getName());}
        names.addAll(labels);names.notifyDataSetChanged();};update.run();
      query.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){update.run();}public void afterTextChanged(Editable e){}});
      AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle(single?"Escolher PNG":"Selecionar pasta").setView(body).setNegativeButton("Cancelar",null);
      if(!single)b.setPositiveButton("Usar esta pasta",null);
      AlertDialog dialog=b.create();dialog.show();
      if(!single)dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{getPreferences(MODE_PRIVATE).edit().putString("last_png_folder",dir.getPath()).apply();dialog.dismiss();scanLocalFolder(dir);});
      list.setOnItemClickListener((a,v,i,id)->{File f=visible.get(i);dialog.dismiss();if(f.isDirectory())openLocalPicker(f,single);else{getPreferences(MODE_PRIVATE).edit().putString("last_png_folder",dir.getPath()).apply();importSinglePng(Uri.fromFile(f));}});
    }catch(Exception e){error(e);}
  }
  void scanLocalFolder(File dir){
    final TextureDb bank=db;if(bank==null||txt==null)return;setBusy("Lendo arquivos da pasta diretamente…");
    worker.execute(()->{try{
      LocalPngFolder.Scan result=LocalPngFolder.scan(dir);ArrayList<FolderMatcher.Source> files=new ArrayList<>();
      for(File f:result.pngs){if(cancel)throw new IOException("Operação cancelada");files.add(new FolderMatcher.Source(f.getName(),Uri.fromFile(f).toString(),null));}
      finishFolderScan(bank,files,result.index==null?null:Uri.fromFile(result.index),"Leitura direta • "+dir.getName());
    }catch(Throwable ex){error(ex);}});
  }
  void scanReplacementFolder(Uri tree){
    final TextureDb bank=db;if(bank==null||txt==null)return;setBusy("Cruzando nomes dos PNGs…");
    try{getContentResolver().takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
    worker.execute(()->{try{
      Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));ArrayList<FolderMatcher.Source> files=new ArrayList<>();Uri index=null;
      try(Cursor c=getContentResolver().query(children,new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE},null,null,null)){
        if(c==null)throw new IOException("Pasta indisponível");
        while(c.moveToNext()){if(cancel)throw new IOException("Operação cancelada");String name=c.getString(1),mime=c.getString(2);if(name==null||DocumentsContract.Document.MIME_TYPE_DIR.equals(mime))continue;Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,c.getString(0));
          if(name.equalsIgnoreCase("_indice.csv"))index=uri;else if(LocalPngFolder.isPng(name))files.add(new FolderMatcher.Source(name,uri.toString(),null));
          if(files.size()>50000)throw new IOException("Mais de 50 mil PNGs. Divida a pasta.");
        }}
      finishFolderScan(bank,files,index,"Seletor Android");
    }catch(Throwable ex){error(ex);}});
  }
  void finishFolderScan(TextureDb bank,ArrayList<FolderMatcher.Source> files,Uri index,String method)throws IOException{
    if(files.isEmpty())throw new IOException("Nenhum PNG encontrado nesta pasta. Se o gerenciador mostra os arquivos, tente a opção Leitura direta.");
    Map<String,String> mapped=Collections.emptyMap();String warning="";
    if(index!=null){try(InputStream in=getContentResolver().openInputStream(index)){mapped=FolderMatcher.readIndex(in);}catch(IOException|RuntimeException ex){warning=" • índice CSV indisponível; usando nomes dos arquivos";}}
    ArrayList<FolderMatcher.Source> normalized=new ArrayList<>();for(FolderMatcher.Source f:files)normalized.add(new FolderMatcher.Source(f.file,f.location,mapped.get(FolderMatcher.normal(f.file))));
    FolderMatcher.Plan plan=FolderMatcher.match(bank.entries,normalized);plan.scanMethod=method+warning;int done=0,total=plan.countReady();
    for(FolderMatcher.Match m:plan.records){if(!m.ready())continue;if(cancel)throw new IOException("Operação cancelada");
      try{pngHeader(m.source);if(!FolderMatcher.compatible(m))m.status="PROPORÇÃO DIFERENTE — PRESERVADA";}catch(Exception ex){m.status="PNG INVÁLIDO: "+String.valueOf(ex.getMessage());}
      if(++done%32==0||done==total){int d=done;main.post(()->{if(progress!=null)progress.setMessage("Verificando PNGs: "+d+" / "+total);});}
    }
    if(cancel)throw new IOException("Operação cancelada");
    main.post(()->{if(db!=bank){endBusy();return;}pendingBatch=plan;endBusy();showReplacementReport(plan,false,Collections.emptySet(),Collections.emptyMap());});
  }
  void pngHeader(FolderMatcher.Source src)throws IOException{
    try(InputStream input=getContentResolver().openInputStream(Uri.parse(src.location))){
      if(input==null)throw new IOException("Arquivo indisponível");DataInputStream in=new DataInputStream(new BufferedInputStream(input));
      if(in.readLong()!=0x89504e470d0a1a0aL||in.readInt()!=13||in.readInt()!=0x49484452)throw new IOException("Cabeçalho não é PNG");
      int w=in.readInt(),h=in.readInt();if(w<1||h<1||w>4096||h>4096)throw new IOException("Dimensões fora do limite 4096 × 4096");src.w=w;src.h=h;
    }
  }
  TextureDb.Edit batchEdit(FolderMatcher.Match m,boolean alpha){
    return new TextureDb.Edit(){int[] source;int sw,sh;
      public int scale(){return m.scale;} public boolean replaceAlpha(){return alpha;}
      public int[] apply(TextureDb.Entry e,int[] old,int w,int h)throws IOException{
        if(source==null){
          if((long)m.source.w*m.source.h*16>Runtime.getRuntime().maxMemory())throw new IOException("PNG grande demais para memória disponível");
          BitmapFactory.Options options=new BitmapFactory.Options();options.inPreferredConfig=Bitmap.Config.ARGB_8888;options.inPremultiplied=false;options.inScaled=false;
          Bitmap img;try(InputStream input=getContentResolver().openInputStream(Uri.parse(m.source.location))){if(input==null)throw new IOException("PNG inacessível");img=BitmapFactory.decodeStream(input,null,options);}
          if(img==null)throw new IOException("PNG não pôde ser decodificado");
          try{sw=img.getWidth();sh=img.getHeight();if(sw!=m.source.w||sh!=m.source.h)throw new IOException("PNG foi alterado após a verificação");source=new int[sw*sh];img.getPixels(source,0,sw,0,0,sw,sh);}finally{img.recycle();}
        }
        return sw==w&&sh==h?source.clone():Enhance.resize(source,sw,sh,w,h);
      }
      public void release(){source=null;}
    };
  }
  String batchStatus(FolderMatcher.Match m,boolean finished,Set<Integer> applied,Map<Integer,String> failures){
    if(m.entry==null||!m.ready()||!finished)return m.status;
    return applied.contains(m.entry.index)?"SUBSTITUÍDA":failures.containsKey(m.entry.index)?"FALHA: "+failures.get(m.entry.index):"NÃO APLICADA";
  }
  void showReplacementReport(FolderMatcher.Plan plan,boolean finished,Set<Integer> applied,Map<Integer,String> failures){
    if(db==null)return;
    LinearLayout body=new LinearLayout(this);body.setOrientation(1);body.setPadding(dp(16),dp(8),dp(16),dp(4));
    int ready=plan.countReady(),replaced=finished?applied.size():ready;
    TextView summary=label(plan.pngCount+" PNGs na pasta  •  "+plan.records.size()+" texturas no banco\n"+replaced+(finished?" substituídas":" correspondentes")+"  •  "+(plan.records.size()-replaced)+(finished?" não substituídas":" sem substituição")+"\n"+(plan.pngCount-replaced)+" PNGs não utilizados",14,ACCENT);body.addView(summary);
    if(!plan.scanMethod.isEmpty())body.addView(label(plan.scanMethod,11,MUTED));
    if(!finished)body.addView(label("Será criada uma cópia independente do banco aberto. Ajustes manuais pendentes não entram neste lote.",11,MUTED));
    TextView estimate=label("",12,MUTED);CheckBox hd=new CheckBox(this),alpha=new CheckBox(this);
    if(!finished){hd.setText("Manter HD dos PNGs quando compatível");hd.setTextColor(FG);hd.setChecked(keepBatchHD);body.addView(hd);alpha.setText("Usar transparência do PNG");alpha.setTextColor(FG);alpha.setChecked(useBatchAlpha);body.addView(alpha);body.addView(estimate);
      Runnable update=()->{keepBatchHD=hd.isChecked();useBatchAlpha=alpha.isChecked();for(FolderMatcher.Match m:plan.records)if(m.ready())m.scale=FolderMatcher.scale(m,keepBatchHD);long bytes=FolderMatcher.estimate(plan,keepBatchHD);estimate.setText("DAT estimado (limite 2 GB): "+(bytes/1048576)+" MB. "+(bytes>Integer.MAX_VALUE?"Reduza a resolução.":"Os originais não serão modificados."));};
      hd.setOnCheckedChangeListener((v,c)->update.run());alpha.setOnCheckedChangeListener((v,c)->update.run());update.run();
    }
    TextView help=label(!finished&&ready==0?"Nenhum PNG apto. Confira os motivos abaixo. Se a contagem estiver incompleta, volte e use Leitura direta.":"Toque em uma textura correspondente para comparar original e substituição.",12,MUTED);body.addView(help);
    Spinner filter=new Spinner(this);String[] modes={finished?"Substituídas":"Correspondentes","Não substituídas","PNGs não utilizados","Todas as texturas"};ArrayAdapter<String> filters=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,modes);filter.setAdapter(filters);body.addView(filter,new LinearLayout.LayoutParams(-1,dp(44)));
    EditText query=new EditText(this);query.setSingleLine();query.setTextColor(FG);query.setHintTextColor(MUTED);query.setHint("Buscar nome…");query.setTextSize(14);body.addView(query,new LinearLayout.LayoutParams(-1,dp(44)));
    final ArrayList<FolderMatcher.Match> rows=new ArrayList<>();
    ListView results=new ListView(this);results.setDividerHeight(dp(1));
    BaseAdapter reportAdapter=new BaseAdapter(){
      public int getCount(){return rows.size();}public Object getItem(int n){return rows.get(n);}public long getItemId(int n){return n;}
      public View getView(int n,View v,ViewGroup parent){FolderMatcher.Match m=rows.get(n);LinearLayout row;
        if(v==null){row=new LinearLayout(MainActivity.this);row.setOrientation(1);row.setPadding(dp(8),dp(6),dp(8),dp(6));row.addView(label("",14,FG));row.addView(label("",11,MUTED));v=row;}else row=(LinearLayout)v;
        String name=m.entry==null||filter.getSelectedItemPosition()==2?m.source.file:m.entry.name;TextView t=(TextView)row.getChildAt(0),sub=(TextView)row.getChildAt(1);t.setText(name);
        String state=batchStatus(m,finished,applied,failures);sub.setText(state+(m.source!=null&&m.entry!=null?"  •  "+m.entry.width+"×"+m.entry.height+" → "+m.entry.width*m.scale+"×"+m.entry.height*m.scale:""));sub.setTextColor(m.entry!=null&&m.ready()&&(!finished||applied.contains(m.entry.index))?ACCENT:MUTED);return v;}
    };results.setAdapter(reportAdapter);
    Runnable load=()->{rows.clear();int mode=filter.getSelectedItemPosition();String q=query.getText().toString().toLowerCase(Locale.ROOT).trim();
      if(mode==2){for(FolderMatcher.Match m:plan.unused)if(m.source.file.toLowerCase(Locale.ROOT).contains(q))rows.add(m);for(FolderMatcher.Match m:plan.records)if(m.source!=null&&(!m.ready()||finished&&!applied.contains(m.entry.index))&&m.source.file.toLowerCase(Locale.ROOT).contains(q))rows.add(m);}
      else for(FolderMatcher.Match m:plan.records){boolean matched=m.ready()&&(!finished||applied.contains(m.entry.index));if((mode==0&&!matched)||(mode==1&&matched))continue;String n=m.entry.name.toLowerCase(Locale.ROOT);if(n.contains(q)||m.source!=null&&m.source.file.toLowerCase(Locale.ROOT).contains(q))rows.add(m);}
      reportAdapter.notifyDataSetChanged();};
    filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> p,View v,int pos,long id){load.run();}public void onNothingSelected(AdapterView<?> p){}});
    query.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int b,int c){load.run();}public void afterTextChanged(Editable e){}});
    results.setOnItemClickListener((p,v,i,id)->{if(!busy){FolderMatcher.Match m=rows.get(i);if(m.entry!=null&&m.source!=null&&m.ready()&&(!finished||applied.contains(m.entry.index))){if(!finished)m.scale=FolderMatcher.scale(m,keepBatchHD);compareReplacement(m,finished,finished?lastBatchAlpha:useBatchAlpha);}else toast(batchStatus(m,finished,applied,failures));}});
    body.addView(results,new LinearLayout.LayoutParams(-1,dp(200)));if(!finished&&ready==0)filter.setSelection(2);load.run();
    AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(finished?"Relatório final de substituição":"Conferir substituição em lote").setView(body).setNegativeButton(finished?"Fechar":"Cancelar",null);
    if(!finished)builder.setPositiveButton("Executar ("+ready+")",null);
    AlertDialog dialog=builder.create();dialog.show();
    if(!finished)dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
      if(ready==0){filter.setSelection(2);toast("Nenhuma correspondência válida. Confira os motivos ou use Leitura direta.");return;}
      if(FolderMatcher.estimate(plan,keepBatchHD)>Integer.MAX_VALUE){toast("DAT estimado acima de 2 GB. Desmarque HD ou use uma pasta menor.");return;}
      for(FolderMatcher.Match m:plan.records)if(m.ready())m.scale=FolderMatcher.scale(m,keepBatchHD);
      pendingBatch=plan;dialog.dismiss();Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivityForResult(intent,9);
    });
  }
  void compareReplacement(FolderMatcher.Match m,boolean finished,boolean alpha){
    final TextureDb bank=db;setBusy("Renderizando original e substituição…");
    worker.execute(()->{try{
      int[] src=bank.preview(m.entry);int w=m.entry.width,h=m.entry.height;float f=Math.min(1f,768f/Math.max(w,h));int tw=Math.max(1,Math.round(w*f)),th=Math.max(1,Math.round(h*f));Bitmap original=Bitmap.createBitmap(tw==w&&th==h?src:Enhance.resize(src,w,h,tw,th),tw,th,Bitmap.Config.ARGB_8888);
      TextureDb.Thumb t=bank.previewEdited(m.entry,batchEdit(m,alpha));Bitmap changed=Bitmap.createBitmap(t.pixels,t.w,t.h,Bitmap.Config.ARGB_8888);
      main.post(()->{endBusy();LinearLayout body=new LinearLayout(this);body.setOrientation(1);body.setPadding(dp(12),dp(8),dp(12),dp(12));LinearLayout titles=row();weighted(titles,label("ORIGINAL  "+w+"×"+h,12,MUTED),30);weighted(titles,label("SUBSTITUÍDA  "+w*m.scale+"×"+h*m.scale,12,ACCENT),30);body.addView(titles);LinearLayout images=row();ImageView a=new ImageView(this),b=new ImageView(this);a.setScaleType(ImageView.ScaleType.FIT_CENTER);b.setScaleType(ImageView.ScaleType.FIT_CENTER);a.setBackground(shape(PANEL,6));b.setBackground(shape(PANEL,6));a.setImageBitmap(original);b.setImageBitmap(changed);weighted(images,a,220);weighted(images,b,220);body.addView(images);body.addView(label("PNG: "+m.source.file+" • comparação com a compressão do jogo.",12,MUTED));new AlertDialog.Builder(this).setTitle(m.entry.name).setView(body).setPositiveButton("Voltar",null).show();});
    }catch(Throwable ex){error(ex);}});
  }
  void saveReplacementBank(Uri tree){
    final FolderMatcher.Plan plan=pendingBatch;final TextureDb bank=db;if(plan==null||bank==null)return;
    final boolean alpha=useBatchAlpha;final Map<Integer,TextureDb.Edit> replacements=new LinkedHashMap<>();for(FolderMatcher.Match m:plan.records)if(m.ready())replacements.put(m.entry.index,batchEdit(m,alpha));if(replacements.isEmpty()){toast("Nenhuma correspondência válida");return;}
    setBusy("Substituindo texturas pelo nome…");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);thumbnails.getQueue().clear();
    worker.execute(()->{
      File d=new File(getCacheDir(),"bulk_replace.dat"),t=new File(getCacheDir(),"bulk_replace.toc"),x=new File(getCacheDir(),"bulk_replace.txt");Uri dir=null;ArrayList<Uri> outputs=new ArrayList<>();HashMap<Integer,String> failures=new HashMap<>();
      try{
        int n=bank.export(d,t,replacements,(done,total)->{if(cancel)throw new IOException("Operação cancelada");if(done%32==0||done==total)main.post(()->{if(progress!=null)progress.setMessage("Substituindo: "+done+" / "+total+" registros");});},failures);
        LinkedHashMap<Integer,TextureDb.Edit> applied=new LinkedHashMap<>(replacements);for(int i:failures.keySet())applied.remove(i);if(n!=applied.size())throw new IOException("Contagem de substituição divergente");
        boolean hd=false;for(TextureDb.Edit edit:applied.values())if(edit.scale()>1)hd=true;if(hd)bank.exportTxt(txt,x,applied);
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));String folder="Substituicao_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",Locale.ROOT).format(new Date());dir=targetFile(parent,DocumentsContract.Document.MIME_TYPE_DIR,folder);
        if(n>0){Uri du=targetFile(dir,"application/octet-stream",datName);outputs.add(du);try(InputStream i=new FileInputStream(d);OutputStream o=getContentResolver().openOutputStream(du)){copy(i,o);}Uri tu=targetFile(dir,"application/octet-stream",tocName);outputs.add(tu);try(InputStream i=new FileInputStream(t);OutputStream o=getContentResolver().openOutputStream(tu)){copy(i,o);}if(hd){Uri xu=targetFile(dir,"text/plain",txtName);outputs.add(xu);try(InputStream i=new FileInputStream(x);OutputStream o=getContentResolver().openOutputStream(xu)){copy(i,o);}}}
        Uri report=targetFile(dir,"text/csv","relatorio_substituicao.csv");outputs.add(report);try(OutputStream o=getContentResolver().openOutputStream(report)){if(o==null)throw new IOException("Relatório indisponível");o.write(FolderMatcher.report(plan,applied.keySet(),failures,true).getBytes("UTF-8"));}
        Set<Integer> ids=new HashSet<>(applied.keySet());main.post(()->{getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);endBusy();lastBatch=plan;lastBatchAlpha=alpha;lastApplied=ids;lastFailures=failures;pendingBatch=null;status.setText(n+" texturas substituídas • arquivos em "+folder);showReplacementReport(plan,true,ids,failures);});
      }catch(Throwable ex){for(Uri u:outputs)try{DocumentsContract.deleteDocument(getContentResolver(),u);}catch(Exception ignored){}if(dir!=null)try{DocumentsContract.deleteDocument(getContentResolver(),dir);}catch(Exception ignored){}main.post(()->getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));error(ex);}
      finally{d.delete();t.delete();x.delete();}
    });
  }
  void saveBank(Uri tree){if(db==null||edits.isEmpty())return;Map<Integer,TextureDb.Edit> snapshot=new LinkedHashMap<>(edits);setBusy("Gerando DAT e TOC…");worker.execute(()->{
    File d=new File(getCacheDir(),"edited.dat"),t=new File(getCacheDir(),"edited.toc"),x=new File(getCacheDir(),"edited.txt");Uri dir=null,du=null,tu=null,xu=null;
    try{int n=db.export(d,t,snapshot,(done,total)->{if(cancel)throw new IOException("Operação cancelada");if(done%128==0||done==total)main.post(()->{if(progress!=null)progress.setMessage("Validando texturas: "+done+" / "+total);});});
      boolean hd=false;for(TextureDb.Edit edit:snapshot.values())if(edit.scale()>1)hd=true;boolean writeTxt=hd&&txt!=null;if(writeTxt)db.exportTxt(txt,x,snapshot);
      Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));dir=targetFile(parent,DocumentsContract.Document.MIME_TYPE_DIR,"TextureFusion_"+new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",Locale.ROOT).format(new Date()));du=targetFile(dir,"application/octet-stream",datName);tu=targetFile(dir,"application/octet-stream",tocName);
      try(InputStream i=new FileInputStream(d);OutputStream o=getContentResolver().openOutputStream(du)){copy(i,o);}try(InputStream i=new FileInputStream(t);OutputStream o=getContentResolver().openOutputStream(tu)){copy(i,o);}if(writeTxt){xu=targetFile(dir,"text/plain",txtName);try(InputStream i=new FileInputStream(x);OutputStream o=getContentResolver().openOutputStream(xu)){copy(i,o);}}
      main.post(()->{endBusy();new AlertDialog.Builder(this).setTitle("Exportação concluída").setMessage(n+" texturas editadas. DAT e TOC validados"+(writeTxt?" e TXT atualizado":"")+" em uma nova pasta TextureFusion. Os originais não foram modificados.").setPositiveButton("OK",null).show();});
    }catch(Throwable e){if(du!=null)try{DocumentsContract.deleteDocument(getContentResolver(),du);}catch(Exception ignored){}if(tu!=null)try{DocumentsContract.deleteDocument(getContentResolver(),tu);}catch(Exception ignored){}if(xu!=null)try{DocumentsContract.deleteDocument(getContentResolver(),xu);}catch(Exception ignored){}if(dir!=null)try{DocumentsContract.deleteDocument(getContentResolver(),dir);}catch(Exception ignored){}error(e);}finally{d.delete();t.delete();x.delete();}
  });}
  void savePng(Uri u){if(current==null||original==null)return;TextureDb.Entry e=current;int[] px=original,rep=replacement;int rw=repW,rh=repH;Enhance.Settings s=settings();int outputScale=factor;setBusy("Gerando PNG…");worker.execute(()->{try{int w=e.width*outputScale,h=e.height*outputScale;int[] src=rep==null?Enhance.resize(px,e.width,e.height,w,h):Enhance.resize(rep,rw,rh,w,h);int[] dst=Enhance.process(src,w,h,s);int[] alpha=Enhance.resize(px,e.width,e.height,w,h);for(int i=0;i<dst.length;i++)dst[i]=(dst[i]&0xffffff)|(alpha[i]&0xff000000);try(OutputStream o=getContentResolver().openOutputStream(u)){PngWriter.write(o,dst,w,h);}main.post(()->{endBusy();toast("PNG HD salvo: "+w+" × "+h);});}catch(Throwable ex){error(ex);}});}
  @Override protected void onDestroy(){super.onDestroy();cancel=true;thumbnails.shutdownNow();worker.execute(()->realSr.close());worker.shutdown();}
}

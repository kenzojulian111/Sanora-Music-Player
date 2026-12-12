package com.sonora.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as D
import com.sonora.core.audio.FlacMetadataReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.room.withTransaction

/** SAF document IDs, not filesystem paths. Failed scans retain the last committed cache. */
class FlacLibraryScanner(private val context: Context) {
 private val db=LibraryDatabase.get(context)
 private val dao=db.library()
 private val resolver=context.contentResolver
 private data class Document(val uri: Uri,val name: String,val size: Long,val modified: Long)
 suspend fun addFolder(uri: Uri) = withContext(Dispatchers.IO) {
  resolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
  val root=D.buildDocumentUriUsingTree(uri,D.getTreeDocumentId(uri))
  val name=resolver.query(root,arrayOf(D.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use {if(it.moveToFirst()) it.getString(0) else null} ?: "Music folder"
  dao.putFolder(ScannedFolderEntity(uri.toString(),name))
 }
 suspend fun scan(includeMediaStore: Boolean, progress: (String)->Unit) = withContext(Dispatchers.IO) {
  if(includeMediaStore) {
   progress("Reading device audio…")
   val old=dao.inFolder("Device audio").associateBy {it.id}
   val tracks=MediaStoreRepository(context).scan().map { track ->
    val t=track.copy(folder="Device audio")
    // MediaStore changes do not always carry reliable timestamps: inspect headers, never decode audio.
    runCatching {inspect(t,0)}.getOrElse {TrackEntity.from(t)}
   }
   db.withTransaction {dao.put(tracks);dao.remove((old.keys-tracks.map {it.id}.toSet()).toList())}
  }
  dao.folders().forEach { folder ->
   progress("Scanning ${folder.name}…")
   val tree=Uri.parse(folder.uri)
   val files=mutableListOf<Document>()
   fun visit(id: String,depth: Int) {
    check(depth<64) {"Folder nesting too deep"}
    val children=D.buildChildDocumentsUriUsingTree(tree,id)
    resolver.query(children,arrayOf(D.Document.COLUMN_DOCUMENT_ID,D.Document.COLUMN_DISPLAY_NAME,D.Document.COLUMN_MIME_TYPE,D.Document.COLUMN_SIZE,D.Document.COLUMN_LAST_MODIFIED),null,null,null)?.use {c ->
     while(c.moveToNext()) {
      val child=c.getString(0)
      if(c.getString(2)==D.Document.MIME_TYPE_DIR) visit(child,depth+1)
      else files.add(Document(D.buildDocumentUriUsingTree(tree,child),c.getString(1),c.getLong(3),c.getLong(4)))
     }
    } ?: error("Folder permission unavailable: ${folder.name}")
   }
   visit(D.getTreeDocumentId(tree),0)
   val old=dao.inFolder(folder.uri).associateBy {it.id}
   val rows=mutableListOf<TrackEntity>()
   files.filter {it.name.endsWith(".flac",true)}.forEachIndexed { index,file ->
    progress("${folder.name} · ${index+1} FLAC")
    val cached=old[file.uri.toString()]
    val lrc=files.find {it.name.equals(file.name.substringBeforeLast('.')+".lrc",true) && parent(it.uri)==parent(file.uri)}
    val row=if(cached!=null && file.modified>0 && cached.modified==file.modified && cached.fileSize==file.size) cached
     else runCatching {inspect(Track(file.uri.toString(),file.uri.toString(),file.name.substringBeforeLast('.'),"Unknown artist","Unknown album",0,"audio/flac",null,folder=folder.uri,fileSize=file.size),file.modified)}.getOrElse {TrackEntity.from(Track(file.uri.toString(),file.uri.toString(),file.name.substringBeforeLast('.'),"Unknown artist","Unknown album",0,"audio/flac",null,folder=folder.uri,fileSize=file.size),file.modified)}
    rows.add(if(lrc!=null) row.copy(lyrics=runCatching {readText(lrc.uri)}.getOrNull() ?: row.lyrics) else row)
   }
   files.filter {it.name.endsWith(".cue",true)}.forEach { cue ->
    runCatching {
    val text=readText(cue.uri)
    val filename=Regex("FILE\\s+\"([^\"]+)\"",RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
    val sourceFile=files.find {it.name.equals(filename,true) && parent(it.uri)==parent(cue.uri)}
    val source=rows.find {it.uri==sourceFile?.uri.toString()}
    if(source!=null) {
     val total=source.totalSamples
     val sheet=CueParser.parse(text,source.sampleRate,total)
     sheet.tracks.forEach { track -> rows.add(source.copy(id="${cue.uri}#${track.number}",title=track.title,artist=track.performer.ifBlank {source.artist},album=sheet.title.ifBlank {source.album},startFrame=track.startFrame,endFrame=track.endFrame,durationMs=(track.endFrame-track.startFrame)*1000/source.sampleRate,trackNumber=track.number)) }
    }
   }
   }
   db.withTransaction {dao.put(rows);dao.remove((old.keys-rows.map {it.id}.toSet()).toList())}
  }
 }
 private fun parent(uri: Uri)=D.getDocumentId(uri).substringBeforeLast('/', "")
 private fun readText(uri: Uri)=resolver.openInputStream(uri)!!.use { stream -> val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);var size=0;while(true) {val n=stream.read(buffer);if(n<0) break;size+=n;require(size<=1024*1024);out.write(buffer,0,n)};val bytes=out.toByteArray();require(bytes.size<=1024*1024) {"Sidecar too large"};bytes.toString(Charsets.UTF_8) }
 private fun inspect(t: Track,modified: Long): TrackEntity {
  if(t.mimeType !in listOf("audio/flac","audio/x-flac") && !t.uri.endsWith(".flac",true)) return TrackEntity.from(t,modified)
  val meta=resolver.openInputStream(Uri.parse(t.uri))!!.use(FlacMetadataReader::read)
  val s=meta.source
  return TrackEntity.from(t.copy(title=meta.tag("TITLE") ?: t.title,artist=meta.tag("ARTIST") ?: t.artist,album=meta.tag("ALBUM") ?: t.album,
   totalSamples=s.totalSamples,durationMs=s.durationMs,sampleRate=s.sampleRate,bitDepth=s.bitsPerSample,channelCount=s.channels,pictureOffset=meta.pictureOffset,pictureLength=meta.pictureLength,
   lyrics=meta.tag("LYRICS") ?: meta.tag("UNSYNCEDLYRICS"),albumArtist=meta.tag("ALBUMARTIST") ?: "",trackNumber=meta.trackNumber,genre=meta.tags["GENRE"]?.joinToString("; ") ?: "",year=meta.tag("DATE") ?: meta.tag("YEAR")),modified,meta.md5,meta.tag("REPLAYGAIN_TRACK_GAIN"))
 }
}

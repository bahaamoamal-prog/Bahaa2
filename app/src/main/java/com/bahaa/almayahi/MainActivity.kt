package com.bahaa.almayahi

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.room.*
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

enum class SectionType(val label: String) {
    POEMS("القصائد"),
    MY_POEMS("أشعاري"),
    MY_WRITINGS("كتاباتي")
}

@Entity(tableName = "literary_entries")
data class LiteraryEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val poet: String,
    val category: String,
    val content: String,
    val section: SectionType,
    val createdAt: Long = System.currentTimeMillis()
)

class SectionConverter {
    @TypeConverter
    fun fromSection(value: SectionType): String = value.name

    @TypeConverter
    fun toSection(value: String): SectionType = SectionType.valueOf(value)
}

@Dao
interface LiteraryDao {
    @Query("SELECT * FROM literary_entries ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<LiteraryEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: LiteraryEntry): Long

    @Delete
    suspend fun delete(entry: LiteraryEntry)
}

@Database(entities = [LiteraryEntry::class], version = 1, exportSchema = false)
@TypeConverters(SectionConverter::class)
abstract class LiteraryDatabase : RoomDatabase() {
    abstract fun dao(): LiteraryDao

    companion object {
        @Volatile
        private var INSTANCE: LiteraryDatabase? = null

        fun getInstance(context: Context): LiteraryDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LiteraryDatabase::class.java,
                    "bahaa_almayahi_offline.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

class LiteraryViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = LiteraryDatabase.getInstance(application).dao()

    val selectedSection = MutableStateFlow(SectionType.POEMS)
    val selectedCategory = MutableStateFlow("الكل")
    val searchQuery = MutableStateFlow("")

    val visibleEntries: StateFlow<List<LiteraryEntry>> = combine(
        dao.observeAll(),
        selectedSection,
        selectedCategory,
        searchQuery
    ) { all, section, category, query ->
        all.filter { entry ->
            val matchSection = entry.section == section
            val matchCategory = category == "الكل" || entry.category == category
            val matchQuery = query.isBlank() ||
                entry.title.contains(query, ignoreCase = true) ||
                entry.poet.contains(query, ignoreCase = true) ||
                entry.content.contains(query, ignoreCase = true)
            matchSection && matchCategory && matchQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun addEntry(title: String, poet: String, category: String, content: String, section: SectionType) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.insert(
                LiteraryEntry(
                    title = title.trim().ifEmpty { "بدون عنوان" },
                    poet = poet.trim().ifEmpty { if (section == SectionType.POEMS) "غير معروف" else "بهاء المياحي" },
                    category = category.trim().ifEmpty { "عام" },
                    content = content.trim(),
                    section = section
                )
            )
        }
    }

    fun deleteEntry(entry: LiteraryEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.delete(entry)
        }
    }

    suspend fun extractTextFromFile(uri: Uri): Pair<String, String> = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        val mime = context.contentResolver.getType(uri).orEmpty()
        val rawName = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.substringBeforeLast('.')
            ?.take(80)
            ?: "موسوعة مستوردة"
        val maxChars = 1_500_000
        val text = StringBuilder()

        if (mime.contains("pdf") || uri.toString().lowercase().endsWith(".pdf")) {
            PDFBoxResourceLoader.init(context)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                PDDocument.load(
                    stream,
                    MemoryUsageSetting.setupMixed(16L * 1024 * 1024)
                ).use { doc ->
                    val stripper = PDFTextStripper()
                    for (page in 1..doc.numberOfPages) {
                        stripper.startPage = page
                        stripper.endPage = page
                        val pageText = stripper.getText(doc)
                        if (pageText.isNotBlank()) {
                            val remaining = maxChars - text.length
                            if (pageText.length > remaining) {
                                text.append(pageText.take(remaining.coerceAtLeast(0)))
                                text.append("\n\n... [تم الاكتفاء بأول 1.5 مليون حرف لحماية ذاكرة الهاتف]")
                                break
                            }
                            text.append(pageText).append('\n')
                        }
                    }
                }
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 16384).use { reader ->
                    val buffer = CharArray(8192)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read == -1) break
                        val remaining = maxChars - text.length
                        if (read > remaining) {
                            text.append(buffer, 0, remaining.coerceAtLeast(0))
                            text.append("\n\n... [تم الاكتفاء بأول 1.5 مليون حرف لحماية ذاكرة الهاتف]")
                            break
                        }
                        text.append(buffer, 0, read)
                    }
                }
            }
        }
        rawName to text.toString().trim()
    }
}

private val AppColorScheme = lightColorScheme(
    primary = Color(0xFF1B4332),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F3DC),
    onPrimaryContainer = Color(0xFF081C15),
    secondary = Color(0xFF8D5B4C),
    onSecondary = Color.White,
    background = Color(0xFFF7F5F0),
    onBackground = Color(0xFF1C1B18),
    surface = Color(0xFFFFFEFA),
    onSurface = Color(0xFF1C1B18),
    surfaceVariant = Color(0xFFECE7DD),
    onSurfaceVariant = Color(0xFF49453E)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = AppColorScheme) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        BahaaApp()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BahaaApp(vm: LiteraryViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val entries by vm.visibleEntries.collectAsState()
    val currentSection by vm.selectedSection.collectAsState()
    val currentCategory by vm.selectedCategory.collectAsState()
    val query by vm.searchQuery.collectAsState()

    val categories = listOf("الكل", "عمودي", "شعبي", "فصيح", "رثاء", "غزل", "خواطر", "موسوعات")

    var isImporting by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var selectedItemForRead by remember { mutableStateOf<LiteraryEntry?>(null) }

    var draftTitle by remember { mutableStateOf("") }
    var draftPoet by remember { mutableStateOf("") }
    var draftCategory by remember { mutableStateOf("عمودي") }
    var draftContent by remember { mutableStateOf("") }
    var isDraftImported by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            isImporting = true
            scope.launch {
                runCatching {
                    vm.extractTextFromFile(uri)
                }.onSuccess { (fileTitle, extractedText) ->
                    isImporting = false
                    if (extractedText.isBlank()) {
                        Toast.makeText(
                            context,
                            "الملف فارغ أو PDF مصوّر بدون طبقة نصية",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        draftTitle = fileTitle
                        draftPoet = if (currentSection == SectionType.POEMS) "" else "بهاء المياحي"
                        draftCategory = if (extractedText.length > 40_000) "موسوعات" else "عمودي"
                        draftContent = extractedText
                        isDraftImported = true
                        showAddDialog = true
                    }
                }.onFailure { error ->
                    isImporting = false
                    val message = if (error is OutOfMemoryError) {
                        "حجم الملف كبير جداً على ذاكرة الهاتف؛ جرّب تقسيمه إلى أجزاء"
                    } else {
                        "تعذر قراءة الملف: ${error.localizedMessage ?: "خطأ غير معروف"}"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoStories,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "بهاء المياحي",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Button(
                        onClick = {
                            if (!isImporting) {
                                filePicker.launch(arrayOf("text/plain", "application/pdf", "*/*"))
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isImporting) "جاري القراءة..." else "استيراد ملف")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .clip(RoundedCornerShape(18.dp))
                ) {
                    Image(
                        painter = painterResource(R.drawable.encyclopedia_banner),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(horizontal = 18.dp)
                    ) {
                        Text(
                            text = "موسوعات",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "مكتبتك الأدبية في مكان واحد",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { vm.searchQuery.value = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("ابحث بالعنوان، الشاعر، أو كلمة داخل النص...") }
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    draftTitle = ""
                    draftPoet = if (currentSection == SectionType.POEMS) "" else "بهاء المياحي"
                    draftCategory = "عمودي"
                    draftContent = ""
                    isDraftImported = false
                    showAddDialog = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "إضافة")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
        ) {
            TabRow(
                selectedTabIndex = currentSection.ordinal,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                SectionType.entries.forEach { section ->
                    Tab(
                        selected = currentSection == section,
                        onClick = { vm.selectedSection.value = section },
                        text = { Text(section.label, fontWeight = FontWeight.SemiBold) }
                    )
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(categories) { cat ->
                    FilterChip(
                        selected = currentCategory == cat,
                        onClick = { vm.selectedCategory.value = cat },
                        label = { Text(cat) }
                    )
                }
            }

            if (isImporting) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("جاري استخراج النص بأمان من الملف...")
                    }
                }
            } else if (entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "لا توجد نصوص في هذا القسم حالياً",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "اضغط «استيراد ملف» لرفع موسوعة أو نص TXT / PDF، أو اضغط + لإضافة نص يدوياً.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(entries, key = { it.id }) { item ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedItemForRead = item },
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { vm.deleteEntry(item) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "حذف")
                                    }
                                }
                                Text(
                                    text = "الشاعر: ${item.poet}  •  التصنيف: ${item.category}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = item.content,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("إضافة إلى ${currentSection.label}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = draftTitle,
                        onValueChange = { draftTitle = it },
                        label = { Text("عنوان القصيدة أو النص") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draftPoet,
                        onValueChange = { draftPoet = it },
                        label = { Text("اسم الشاعر أو الكاتب") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draftCategory,
                        onValueChange = { draftCategory = it },
                        label = { Text("التصنيف (عمودي، شعبي، فصيح، خواطر...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isDraftImported) {
                        Text(
                            text = "تم استخراج ${draftContent.length} حرفاً. سيُحفظ النص كاملاً محلياً."
                        )
                        if (draftContent.contains("تم الاكتفاء بأول 1.5 مليون حرف")) {
                            Text(
                                text = "الملف أكبر من الحد الآمن؛ سيُحفظ أول 1.5 مليون حرف فقط.",
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Text(
                            text = draftContent.take(4_000),
                            maxLines = 12,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        OutlinedTextField(
                            value = draftContent,
                            onValueChange = { draftContent = it },
                            label = { Text("النص الكامل") },
                            minLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (draftContent.isNotBlank()) {
                            vm.addEntry(draftTitle, draftPoet, draftCategory, draftContent, currentSection)
                            showAddDialog = false
                        }
                    }
                ) {
                    Text("حفظ محلياً")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("إلغاء")
                }
            }
        )
    }

    selectedItemForRead?.let { item ->
        AlertDialog(
            onDismissRequest = { selectedItemForRead = null },
            title = {
                Column {
                    Text(item.title, fontWeight = FontWeight.Bold)
                    Text(
                        "الشاعر: ${item.poet} (${item.category})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(item.content, style = MaterialTheme.typography.bodyLarge)
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedItemForRead = null }) {
                    Text("إغلاق")
                }
            }
        )
    }
}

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.room.*
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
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
                entry.poet.contains(query, ignoreCase = true)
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
        val rawName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "ملف مستورد"

        val text = if (mime.contains("pdf") || uri.toString().lowercase().endsWith(".pdf")) {
            PDFBoxResourceLoader.init(context)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                PDDocument.load(stream).use { doc ->
                    PDFTextStripper().getText(doc).trim()
                }
            } ?: ""
        } else {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText().trim() }
            } ?: ""
        }
        rawName to text
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme {
                    Surface(modifier = Modifier.fillMaxSize()) {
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

    val categories = listOf("الكل", "عمودي", "شعبي", "فصيح", "رثاء", "غزل", "خواطر")

    var showAddDialog by remember { mutableStateOf(false) }
    var selectedItemForRead by remember { mutableStateOf<LiteraryEntry?>(null) }

    var draftTitle by remember { mutableStateOf("") }
    var draftPoet by remember { mutableStateOf("") }
    var draftCategory by remember { mutableStateOf("عمودي") }
    var draftContent by remember { mutableStateOf("") }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    vm.extractTextFromFile(uri)
                }.onSuccess { (fileTitle, extractedText) ->
                    if (extractedText.isBlank()) {
                        Toast.makeText(context, "الملف فارغ أو لا يحتوي نصاً قابلاً للقراءة", Toast.LENGTH_LONG).show()
                    } else {
                        draftTitle = fileTitle
                        draftPoet = if (currentSection == SectionType.POEMS) "" else "بهاء المياحي"
                        draftContent = extractedText
                        showAddDialog = true
                    }
                }.onFailure {
                    Toast.makeText(context, "تعذر قراءة الملف: ${it.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "بهاء المياحي",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedButton(
                        onClick = {
                            filePicker.launch(arrayOf("text/plain", "application/pdf"))
                        }
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("استيراد PDF / TXT")
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { vm.searchQuery.value = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("ابحث باسم الشاعر أو عنوان القصيدة...") }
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
                    showAddDialog = true
                }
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
            TabRow(selectedTabIndex = currentSection.ordinal) {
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

            if (entries.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("لا توجد نصوص هنا بعد. اضغط + للإضافة أو استورد ملف PDF / TXT.")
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
                                .clickable { selectedItemForRead = item }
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
                    OutlinedTextField(
                        value = draftContent,
                        onValueChange = { draftContent = it },
                        label = { Text("النص الكامل") },
                        minLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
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

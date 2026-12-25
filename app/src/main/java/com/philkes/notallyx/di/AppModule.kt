package com.philkes.notallyx.di

import android.content.ContextWrapper
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.presentation.viewmodel.edit.EditActivityViewModel
import com.philkes.notallyx.presentation.viewmodel.edit.NoteModel
import com.philkes.notallyx.presentation.viewmodel.main.MainActivityViewModel
import com.philkes.notallyx.presentation.viewmodel.main.OrphanedImagesViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.ArchivedViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.DeletedViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.DisplayLabelViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.DriveBackupViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.LabelsViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.NotesFragmentViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.NotesViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.RemindersViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.SettingsViewModel
import com.philkes.notallyx.presentation.viewmodel.main.fragment.UnlabeledViewModel
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.utils.AutoRemoveDeletedNotesWorker
import com.philkes.notallyx.utils.backup.drive.DriveAuthorization
import com.philkes.notallyx.utils.backup.drive.DriveBackupWorker
import com.philkes.notallyx.utils.backup.drive.DriveBackups
import com.philkes.notallyx.utils.backup.drive.GoogleDriveAuthorization
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.workerOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val storageModule = module {
    single { NotallyXPreferences.getInstance(androidContext() as ContextWrapper) }
    single { NotallyDatabase.getDatabase(androidContext() as ContextWrapper) }
}

val driveModule = module {
    single<DriveAuthorization> { GoogleDriveAuthorization(androidContext()) }
    single { DriveBackups(androidContext() as ContextWrapper, get(), get()) }
}

val workerModule = module {
    workerOf(::AutoRemoveDeletedNotesWorker)
    workerOf(::DriveBackupWorker)
}

val viewModelModule = module {
    viewModelOf(::MainActivityViewModel)
    viewModelOf(::OrphanedImagesViewModel)
    viewModelOf(::NotesFragmentViewModel)
    viewModelOf(::NotesViewModel)
    viewModelOf(::ArchivedViewModel)
    viewModelOf(::DeletedViewModel)
    viewModelOf(::DisplayLabelViewModel)
    viewModelOf(::LabelsViewModel)
    viewModelOf(::RemindersViewModel)
    viewModelOf(::SettingsViewModel)
    viewModelOf(::DriveBackupViewModel)
    viewModelOf(::UnlabeledViewModel)
    viewModelOf(::NoteModel)
    viewModelOf(::EditActivityViewModel)
}

val appModules = listOf(storageModule, driveModule, workerModule, viewModelModule)

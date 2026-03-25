package com.game.puzzle2048.vault

interface VaultCameraHost {
    val photoService: VaultPhotoService
    val importService: VaultImportService
    val syncController: VaultSyncController
    val hasMasterKey: Boolean
}

interface VaultInboxHost {
    val inboxService: VaultInboxService
    val hasMasterKey: Boolean
}

interface VaultNotesHost {
    val notesService: VaultNotesService
}
package dev.miniapp.platform

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.miniapp.catalog.Catalog
import javax.inject.Singleton

/**
 * The one place that says which blocks this app knows. The gateway gets it, and every screen and check asks the
 * gateway or gets the same object.
 *
 * This is the app as people get it: the catalog as it ships, with what is not finished held back.
 */
@Module
@InstallIn(SingletonComponent::class)
object CatalogModule {
    @Provides
    @Singleton
    fun catalog(): Catalog = Catalog.standard
}

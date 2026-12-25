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
 * This is the build that only the device tests install. It knows every block, so that what the shipped catalog holds
 * back stays tested on a phone. The shipped builds have their own copy of this file.
 */
@Module
@InstallIn(SingletonComponent::class)
object CatalogModule {
    @Provides
    @Singleton
    fun catalog(): Catalog = Catalog.standard.withEverythingReleased()
}

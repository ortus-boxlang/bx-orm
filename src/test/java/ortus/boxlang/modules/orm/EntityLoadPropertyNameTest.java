/**
 * [BoxLang]
 *
 * Copyright [2023] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.orm;

import static com.google.common.truth.Truth.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import ortus.boxlang.runtime.scopes.Key;
import tools.BaseORMTest;

/**
 * BLMODULES-334: entityLoad filters, sort orders and entityLoadByExample work for properties named in PascalCase
 * ({@code BlogName}, {@code UserId}), which Hibernate registers decapitalized ({@code blogName}, {@code userId}).
 * <p>
 * Each test writes its rows in a transaction and rolls it back, so nothing is left in the database.
 */
@DisplayName( "entityLoad works with PascalCase property names" )
public class EntityLoadPropertyNameTest extends BaseORMTest {

	/** Seeds two blogs and a user inside the transaction the test body runs in. */
	private static final String SEED = """
	                                   alpha = entityNew( "GxBlog", { BlogName : "Alpha" } );
	                                   beta  = entityNew( "GxBlog", { BlogName : "Beta" } );
	                                   entitySave( alpha );
	                                   entitySave( beta );
	                                   entitySave( entityNew( "GxUser", { UserName : "greg" } ) );
	                                   """;

	/**
	 * Run a BoxLang script after {@link #SEED} inside a transaction that is rolled back, so no rows are left behind.
	 *
	 * @param body The script to run after seeding.
	 */
	private void run( String body ) {
		instance.executeSource( "transaction {\n" + SEED + body + "\ntransactionRollback();\n}", context );
	}

	/**
	 * A filter struct naming a PascalCase property of a tag-based entity ({@code BlogName}) finds the row.
	 */
	@DisplayName( "a filter on a PascalCase property of a tag entity" )
	@Test
	public void testTagEntityFilter() {
		run( """
		     byName = entityLoad( "GxBlog", { BlogName : "Alpha" } ).len();
		     byId   = entityLoad( "GxBlog", { BlogId : alpha.getBlogId() }, true ).getBlogName();
		     """ );
		assertThat( variables.get( Key.of( "byName" ) ) ).isEqualTo( 1 );
		assertThat( variables.getAsString( Key.of( "byId" ) ) ).isEqualTo( "Alpha" );
	}

	/**
	 * A filter struct naming a PascalCase property of a script entity ({@code UserName}) finds the row.
	 */
	@DisplayName( "a filter on a PascalCase property of a script entity" )
	@Test
	public void testScriptEntityFilter() {
		run( """
		     result = entityLoad( "GxUser", { UserName : "greg" } ).len();
		     """ );
		assertThat( variables.get( result ) ).isEqualTo( 1 );
	}

	/**
	 * A filter key written in another letter case ({@code blogname}) resolves to the declared property.
	 */
	@DisplayName( "a filter key in another letter case" )
	@Test
	public void testFilterKeyCase() {
		run( """
		     result = entityLoad( "GxBlog", { blogname : "Beta" } ).len();
		     """ );
		assertThat( variables.get( result ) ).isEqualTo( 1 );
	}

	/**
	 * A sort order on a PascalCase property ({@code BlogName desc}) sorts by that property.
	 */
	@DisplayName( "a sort order on a PascalCase property" )
	@Test
	public void testSortOrder() {
		run( """
		     blogs  = entityLoad( "GxBlog", {}, "BlogName desc" );
		     result = blogs.map( ( b ) => b.getBlogName() ).filter( ( n ) => n == "Alpha" || n == "Beta" ).toList();
		     """ );
		assertThat( variables.getAsString( result ) ).isEqualTo( "Beta,Alpha" );
	}

	/**
	 * {@code entityLoadByExample()} with an example entity whose PascalCase property is set finds the row.
	 */
	@DisplayName( "entityLoadByExample with a PascalCase property" )
	@Test
	public void testLoadByExample() {
		run( """
		     result = entityLoadByExample( entityNew( "GxBlog", { BlogName : "Alpha" } ) ).len();
		     """ );
		assertThat( variables.get( result ) ).isEqualTo( 1 );
	}
}

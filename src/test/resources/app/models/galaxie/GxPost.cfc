<!--- BLMODULES-335/336: a boolean property and a many-to-one, compared with literals in HQL --->
<cfcomponent persistent="true" table="gx_post">
	<cfproperty name="PostId" fieldtype="id" generator="native">
	<cfproperty name="Title" ormtype="string">
	<cfproperty name="Released" ormtype="boolean">
	<cfproperty name="BlogRef" fieldtype="many-to-one" cfc="GxBlog" fkcolumn="BlogRef">
</cfcomponent>
